package io.gamov.irontrainer.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.quarkus.test.junit.QuarkusTest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/** V15 on databases of its own, with rows already in place. */
@QuarkusTest
class ActivityKeyMigrationTest {

    private static final String DATABASE = "activity_key_migration";
    private static final String KEY = "SELECT pg_get_constraintdef(oid) FROM pg_constraint"
            + " WHERE conrelid = 'activities'::regclass AND contype = 'p'";
    /** Every column of every row; the file node changes when the table is rewritten. */
    private static final String CONTENT = "SELECT count(*) || ' ' || md5(string_agg(a::text, '|' ORDER BY athlete_id, id))"
            + " || ' ' || pg_relation_filenode('activities') FROM activities a";
    /** The SQL to go back, as in ADR 0082. */
    private static final String GO_BACK = "ALTER TABLE activities DROP CONSTRAINT activities_pkey,"
            + " ADD CONSTRAINT activities_pkey PRIMARY KEY (id);"
            + " DELETE FROM flyway_schema_history WHERE version = '15'";

    private PGSimpleDataSource db;

    @BeforeEach
    void createDatabase() throws SQLException {
        sql(open(null), "DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
        sql(open(null), "CREATE DATABASE " + DATABASE);
        db = open(DATABASE);
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        sql(open(null), "DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
    }

    @Test
    void keepsEveryRowWhenUpgradingFromTheVersionBefore() throws SQLException {
        flyway().target("14").load().migrate();
        assertEquals("PRIMARY KEY (id)", text(KEY));
        insertRows();
        String before = text(CONTENT);

        assertEquals(1, flyway().target("15").load().migrate().migrationsExecuted);

        assertEquals(before, text(CONTENT));
        assertKeyedPerAthlete();
    }

    /** Production history: V1 and V2 applied by hand, Flyway baselined at 2. */
    @Test
    void keepsEveryRowWhenUpgradingFromAHandAppliedBaseline() throws SQLException {
        flyway().target("2").load().migrate();
        sql(db, "DROP TABLE flyway_schema_history");
        insertRows();
        String columns = "SELECT md5(string_agg(concat_ws('~', id, athlete_id, sport, start_date, name, tss,"
                + " raw_json, created_at), '|' ORDER BY id)) FROM activities";
        String before = text(columns);

        flyway().baselineOnMigrate(true).baselineVersion("2").load().migrate();

        assertEquals(before, text(columns));
        assertKeyedPerAthlete();
    }

    @Test
    void migratesAnEmptyDatabase() throws SQLException {
        flyway().load().migrate();
        assertEquals("0", text("SELECT count(*) FROM activities"));
        sql(db, "INSERT INTO athlete (id) VALUES (1), (2) ON CONFLICT DO NOTHING");
        sql(db, activity(1, 1));
        assertKeyedPerAthlete();
    }

    @Test
    void goingBackKeepsEveryRowUnlessTwoAthletesShareAnId() throws SQLException {
        flyway().target("14").load().migrate();
        insertRows();
        String before = text(CONTENT);
        flyway().target("15").load().migrate();

        sql(db, activity(2, 1));
        SQLException refused = assertThrows(SQLException.class, () -> sql(db, GO_BACK));
        assertEquals("23505", refused.getSQLState());
        assertEquals("PRIMARY KEY (athlete_id, id)", text(KEY));

        sql(db, "DELETE FROM activities WHERE athlete_id = 2 AND id = 1");
        sql(db, GO_BACK);

        assertEquals("PRIMARY KEY (id)", text(KEY));
        assertEquals(before, text(CONTENT));
        assertEquals("14", text("SELECT max(version::int)::text FROM flyway_schema_history"));
    }

    private void assertKeyedPerAthlete() throws SQLException {
        assertEquals("PRIMARY KEY (athlete_id, id)", text(KEY));
        sql(db, activity(2, 1));
        SQLException repeated = assertThrows(SQLException.class, () -> sql(db, activity(2, 1)));
        assertEquals("23505", repeated.getSQLState());
    }

    /** 1,000 rows of athletes 1 and 3; athlete 2 has none. */
    private void insertRows() throws SQLException {
        sql(db, "INSERT INTO athlete (id) VALUES (1), (2), (3) ON CONFLICT DO NOTHING");
        sql(db, "INSERT INTO activities (id, athlete_id, sport, start_date, name, tss, raw_json, created_at)"
                + " SELECT g, 1 + 2 * (g % 2), 'Run', '2024-01-01T08:00:00', 'Straße ' || g, g / 7.0,"
                + " CASE WHEN g % 3 = 0 THEN NULL ELSE repeat(md5(g::text), 100) END, '2024-01-01'"
                + " FROM generate_series(1, 1000) g");
    }

    private static String activity(int athleteId, long id) {
        return "INSERT INTO activities (id, athlete_id, sport, start_date) VALUES (" + id + ", " + athleteId
                + ", 'Run', '2024-01-01T08:00:00')";
    }

    private FluentConfiguration flyway() {
        return Flyway.configure().dataSource(db).locations("db/migration").outOfOrder(true);
    }

    private static PGSimpleDataSource open(String database) {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setURL(config("quarkus.datasource.jdbc.url"));
        ds.setUser(config("quarkus.datasource.username"));
        ds.setPassword(config("quarkus.datasource.password"));
        if (database != null) ds.setDatabaseName(database);
        return ds;
    }

    private static String config(String key) {
        return ConfigProvider.getConfig().getValue(key, String.class);
    }

    private static void sql(PGSimpleDataSource db, String statements) throws SQLException {
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) {
            s.execute(statements);
        }
    }

    private String text(String query) throws SQLException {
        try (Connection c = db.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(query)) {
            rs.next();
            return rs.getString(1);
        }
    }
}
