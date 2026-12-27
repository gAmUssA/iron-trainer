package io.gamov.irontrainer.app;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** POST /api/health/ingest writes a payload's days together: merge rules, isolation of
 * a bad day, concurrent posts, lost connections, and a bound on the statements it runs. */
@QuarkusTest
@TestProfile(HealthIngestBulkTest.Profile.class)
class HealthIngestBulkTest {

    static final int AID = 6055;
    static final int POOL_SIZE = 5;
    static final String TOKEN = "health-ingest-bulk-token";
    static final LocalDate FIRST = LocalDate.of(2025, 1, 1);

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("irontrainer.auth-required", "true",
                    "quarkus.hibernate-orm.statistics", "true",
                    // The pool refuses a minimum above the maximum.
                    "quarkus.datasource.jdbc.min-size", String.valueOf(POOL_SIZE),
                    "quarkus.datasource.jdbc.max-size", String.valueOf(POOL_SIZE));
        }
    }

    @Inject
    EntityManager em;

    @Inject
    SessionFactory sessions;

    @Inject
    DataSource dataSource;

    @BeforeEach
    void seed() {
        sql("DELETE FROM athlete WHERE id = " + AID);
        sql("INSERT INTO athlete (id) VALUES (" + AID + ")");
        sql("INSERT INTO device_token (athlete_id, token_hash) VALUES (" + AID + ", '"
                + BearerAuthFilter.sha256(TOKEN) + "')");
        // A sequence counts statements even when their transaction rolls back.
        sql("CREATE SEQUENCE ingest_writes");
        sql("CREATE FUNCTION count_ingest_write() RETURNS trigger LANGUAGE plpgsql AS "
                + "'BEGIN PERFORM nextval(''ingest_writes''); RETURN NULL; END'");
        sql("CREATE TRIGGER count_ingest_write BEFORE INSERT ON daily_recovery "
                + "FOR EACH STATEMENT EXECUTE FUNCTION count_ingest_write()");
    }

    @AfterEach
    void cleanUp() {
        sql("DROP TRIGGER IF EXISTS drop_connection ON daily_recovery");
        sql("DROP FUNCTION IF EXISTS drop_connection()");
        sql("DROP TRIGGER count_ingest_write ON daily_recovery");
        sql("DROP FUNCTION count_ingest_write()");
        sql("DROP SEQUENCE ingest_writes");
        sql("DELETE FROM health_ingest_log WHERE athlete_id = " + AID);
        sql("DELETE FROM athlete WHERE id = " + AID);
    }

    @Test
    void aLongBackfillTakesOneWriteAndAFixedNumberOfQueries() {
        Statistics stats = sessions.getStatistics();
        stats.clear();
        post(payload(metric("resting_heart_rate", 180, 48))).body("ok", is(true)).body("days", is(180));

        assertEquals(180, count("daily_recovery"));
        assertEquals(1, number("SELECT last_value FROM ingest_writes"));
        // The token lookup and the audit row.
        assertTrue(stats.getPrepareStatementCount() <= 4,
                () -> "Hibernate statements: " + stats.getPrepareStatementCount());
    }

    @Test
    void laterValuesWinPerFieldAndMissingFieldsKeepTheirValue() {
        post(payload(metric("heart_rate_variability", 2, 60), metric("resting_heart_rate", 2, 48),
                "{\"name\":\"sleep_analysis\",\"data\":[{\"sleepStart\":\"2024-12-31 23:00:00 -0400\","
                        + "\"sleepEnd\":\"2025-01-01 07:00:00 -0400\",\"totalSleep\":7.5,\"deep\":1.2}]}"))
                .body("days", is(2));
        sql("UPDATE daily_recovery SET updated_at = '2000-01-01T00:00:00' WHERE athlete_id = " + AID);

        // One stored day and two new ones in a single payload.
        post(payload("{\"name\":\"resting_heart_rate\",\"data\":[{\"date\":\"2025-01-01\",\"qty\":51},"
                + "{\"date\":\"2025-01-03\",\"qty\":52},{\"date\":\"2025-01-04\",\"qty\":53}]}"))
                .body("days", is(3));

        given().header("Authorization", "Bearer " + TOKEN).get("/api/health/recovery?days=10")
                .then().statusCode(200)
                .body("days.date", is(List.of("2025-01-04", "2025-01-03", "2025-01-02", "2025-01-01")))
                .body("days[3].rhr_bpm", is(51f))
                .body("days[3].hrv_ms", is(60f))
                .body("days[3].source", is("com.apple.health"))
                .body("days[3].sleep_h", is(7.5f))
                .body("days[3].deep_h", is(1.2f))
                .body("days[3].sleep_start", is("2024-12-31T23:00:00-04:00"))
                .body("days[3].sleep_end", is("2025-01-01T07:00:00-04:00"))
                .body("days[1].rhr_bpm", is(52f))
                .body("days[1].hrv_ms", nullValue());
        assertEquals(3, count("daily_recovery", "updated_at > '2000-01-01T00:00:00'"));
        assertEquals(1, count("daily_recovery", "updated_at = '2000-01-01T00:00:00'"));
    }

    @Test
    void everyMetricLandsInItsOwnColumn() {
        List<String> names = List.of("heart_rate_variability", "resting_heart_rate", "weight_body_mass",
                "body_fat_percentage", "body_mass_index", "vo2max", "respiratory_rate",
                "apple_sleeping_wrist_temperature", "cardio_recovery", "blood_oxygen_saturation", "active_energy",
                "apple_exercise_time", "step_count", "cycling_functional_threshold_power");
        List<String> columns = List.of("hrv_ms", "rhr_bpm", "weight_kg", "body_fat_pct", "bmi", "vo2max",
                "respiratory_rate", "wrist_temp_c", "hr_recovery_bpm", "spo2_pct", "active_energy_kcal",
                "exercise_min", "step_count", "cycling_ftp_w");
        List<String> metrics = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            metrics.add(metric(names.get(i), 1, 11 + i));
        }
        metrics.add("{\"name\":\"sleep_analysis\",\"data\":[{\"sleepEnd\":\"2025-01-01\","
                + "\"totalSleep\":7,\"deep\":1,\"rem\":2,\"awake\":0.5}]}");
        post(payload(metrics.toArray(String[]::new))).body("days", is(1));

        ValidatableResponse day = given().header("Authorization", "Bearer " + TOKEN)
                .get("/api/health/recovery").then().statusCode(200);
        for (int i = 0; i < columns.size(); i++) {
            day.body("days[0]." + columns.get(i), is(11f + i));
        }
        day.body("days[0].sleep_h", is(7f)).body("days[0].deep_h", is(1f))
                .body("days[0].rem_h", is(2f)).body("days[0].awake_h", is(0.5f));
    }

    @Test
    void oneBadDayDoesNotFailTheOthers() {
        // Postgres rejects a NUL character in text.
        post(payload(metric("resting_heart_rate", 5, 48),
                "{\"name\":\"heart_rate_variability\",\"data\":[{\"date\":\"2025-01-03\",\"qty\":60,"
                        + "\"source\":\"bad\\u0000source\"}]}"))
                .body("ok", is(true)).body("days", is(4));
        assertEquals(4, count("daily_recovery"));
        assertEquals(0, count("daily_recovery", "date = '2025-01-03'"));
        assertEquals(1, count("health_ingest_log", "ok AND days_stored = 4 AND records = 6"));
    }

    @Test
    void onlyNewDaysUseAnId() {
        post(payload(metric("resting_heart_rate", 5, 48))).body("days", is(5));
        long lastId = number("SELECT last_value FROM daily_recovery_id_seq");
        String ids = text("SELECT string_agg(id::text, ',' ORDER BY date) FROM daily_recovery WHERE athlete_id = "
                + AID);

        post(payload(metric("resting_heart_rate", 7, 50))).body("days", is(7));

        assertEquals(lastId + 2, number("SELECT last_value FROM daily_recovery_id_seq"));
        assertEquals(ids, text("SELECT string_agg(id::text, ',' ORDER BY date) FROM daily_recovery "
                + "WHERE rhr_bpm = 50 AND date < '2025-01-06' AND athlete_id = " + AID));
        assertEquals(7, count("daily_recovery", "rhr_bpm = 50"));
    }

    @Test
    void aDroppedConnectionIsRetriedWithAllDays() {
        dropConnectionsWhen("last_value = 1", false);
        post(payload(metric("resting_heart_rate", 60, 48))).body("ok", is(true)).body("days", is(60));
        assertEquals(60, count("daily_recovery"));
        assertEquals(2, number("SELECT last_value FROM ingest_writes"));
    }

    @Test
    void aRestartThatKillsEveryPooledConnectionLosesNoDays() throws Exception {
        dropConnectionsWhen("last_value = 1", true);
        eachPooledConnection(c -> { });
        try {
            post(payload(metric("resting_heart_rate", 60, 48))).body("ok", is(true)).body("days", is(60));
        } finally {
            // Using a dead connection once removes it, so later tests get a clean pool.
            eachPooledConnection(c -> {
                try (Statement st = c.createStatement()) {
                    st.execute("SELECT 1");
                } catch (SQLException dead) {
                    assertEquals("57P01", dead.getSQLState());
                }
            });
        }
        assertEquals(60, count("daily_recovery"));
    }

    @Test
    void aDatabaseThatKeepsFailingStopsTheIngest() {
        dropConnectionsWhen("true", false);
        post(payload(metric("resting_heart_rate", 60, 48))).body("ok", is(true)).body("days", is(0));
        assertEquals(0, count("daily_recovery"));
        // One write and one retry per connection the pool can hold, not one per day.
        assertEquals(1 + POOL_SIZE, number("SELECT last_value FROM ingest_writes"));
    }

    @Test
    void losingTheDatabaseDuringThePerDayRetryKeepsWhatIsStored() {
        // The bulk write fails on the bad last day before it reaches the trigger.
        dropConnectionsWhen("last_value > 2", false);
        post(payload(metric("resting_heart_rate", 9, 48),
                "{\"name\":\"heart_rate_variability\",\"data\":[{\"date\":\"2025-01-10\",\"qty\":60,"
                        + "\"source\":\"bad\\u0000source\"}]}"))
                .body("ok", is(true)).body("days", is(2));
        assertEquals(2, count("daily_recovery"));
        assertEquals(2 + 1 + POOL_SIZE, number("SELECT last_value FROM ingest_writes"));
    }

    @Test
    void anUnauthenticatedPostStoresNothingAndStillSucceeds() {
        given().contentType("application/json").body(payload(metric("resting_heart_rate", 3, 48)))
                .post("/api/health/ingest")
                .then().statusCode(200)
                .body("ok", is(true)).body("days", is(0)).body("parsed.records", is(3));
        assertEquals(0, count("daily_recovery"));
        assertEquals(0, number("SELECT count(*) FROM pg_sequences WHERE sequencename = 'ingest_writes' "
                + "AND last_value IS NOT NULL"));
    }

    @Test
    void aFailingAuditLogDoesNotFailTheIngest() {
        sql("ALTER TABLE health_ingest_log RENAME TO health_ingest_log_away");
        try {
            post(payload(metric("resting_heart_rate", 2, 48))).body("ok", is(true)).body("days", is(2));
        } finally {
            sql("ALTER TABLE health_ingest_log_away RENAME TO health_ingest_log");
        }
        assertEquals(2, count("daily_recovery"));
    }

    @Test
    void concurrentPostsOfTheSameDaysKeepEveryField() throws Exception {
        String[] metrics = {"heart_rate_variability", "resting_heart_rate", "weight_body_mass", "respiratory_rate"};
        String[] columns = {"hrv_ms", "rhr_bpm", "weight_kg", "respiratory_rate"};
        int rounds = 5;
        ExecutorService pool = Executors.newFixedThreadPool(metrics.length);
        try {
            for (int round = 0; round < rounds; round++) {
                sql("DELETE FROM daily_recovery WHERE athlete_id = " + AID);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Integer>> posts = new ArrayList<>();
                for (int i = 0; i < metrics.length; i++) {
                    // Half of the posts list their days newest first.
                    String body = payload(metric(metrics[i], 60, 40 + i, i % 2 == 1));
                    posts.add(pool.submit(() -> {
                        start.await();
                        return post(body).extract().path("days");
                    }));
                }
                start.countDown();
                for (Future<Integer> p : posts) {
                    assertEquals(60, p.get());
                }
                assertEquals(60, count("daily_recovery"));
                for (int i = 0; i < columns.length; i++) {
                    assertEquals(60, count("daily_recovery", columns[i] + " = " + (40 + i)), columns[i]);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        // One write per post: no post deadlocked into the per-day retry.
        assertEquals(rounds * metrics.length, number("SELECT last_value FROM ingest_writes"));
    }

    private interface ConnectionUse {
        void accept(Connection c) throws SQLException;
    }

    /** Holds as many connections as the pool allows at once, so each is a different one. */
    private void eachPooledConnection(ConnectionUse use) throws SQLException {
        List<Connection> held = new ArrayList<>();
        try {
            for (int i = 0; i < POOL_SIZE; i++) {
                held.add(dataSource.getConnection());
            }
            for (Connection c : held) {
                use.accept(c);
            }
        } finally {
            for (Connection c : held) {
                c.close();
            }
        }
    }

    /** Ends the writing database session during a write, and first every other one when
     * {@code all}. Runs after the counting trigger, because triggers fire in name order. */
    private void dropConnectionsWhen(String condition, boolean all) {
        String others = "PERFORM pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = current_database()"
                + " AND backend_type = ''client backend'' AND pid <> pg_backend_pid(); ";
        sql("CREATE FUNCTION drop_connection() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN IF (SELECT " + condition
                + " FROM ingest_writes) THEN " + (all ? others : "")
                + "PERFORM pg_terminate_backend(pg_backend_pid()); END IF; RETURN NULL; END'");
        sql("CREATE TRIGGER drop_connection BEFORE INSERT ON daily_recovery "
                + "FOR EACH STATEMENT EXECUTE FUNCTION drop_connection()");
    }

    private static ValidatableResponse post(String body) {
        return given().header("Authorization", "Bearer " + TOKEN).contentType("application/json").body(body)
                .post("/api/health/ingest").then().statusCode(200).body("days", notNullValue());
    }

    private static String payload(String... metrics) {
        return "{\"data\":{\"metrics\":[" + String.join(",", metrics) + "]}}";
    }

    private static String metric(String name, int days, int qty) {
        return metric(name, days, qty, false);
    }

    private static String metric(String name, int days, int qty, boolean newestFirst) {
        List<String> points = new ArrayList<>();
        for (int d = 0; d < days; d++) {
            LocalDate day = FIRST.plusDays(newestFirst ? days - 1 - d : d);
            points.add("{\"date\":\"" + day + " 07:00:00 -0400\",\"qty\":" + qty
                    + ",\"source\":\"com.apple.health\"}");
        }
        return "{\"name\":\"" + name + "\",\"data\":[" + String.join(",", points) + "]}";
    }

    private void sql(String statement) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery(statement).executeUpdate());
    }

    private long number(String query) {
        return QuarkusTransaction.requiringNew()
                .call(() -> ((Number) em.createNativeQuery(query).getSingleResult()).longValue());
    }

    private String text(String query) {
        return QuarkusTransaction.requiringNew().call(() -> (String) em.createNativeQuery(query).getSingleResult());
    }

    private long count(String table) {
        return count(table, "true");
    }

    private long count(String table, String where) {
        return number("SELECT count(*) FROM " + table + " WHERE athlete_id = " + AID + " AND " + where);
    }
}
