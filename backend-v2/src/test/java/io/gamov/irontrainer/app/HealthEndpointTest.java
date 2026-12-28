package io.gamov.irontrainer.app;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

import io.gamov.irontrainer.DbWork;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.readiness.DailyRecovery;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** POST /api/health/ingest + GET /api/health/recovery. Uses a dedicated default
 * athlete (6001) so the daily_recovery FK is satisfied. */
@QuarkusTest
@TestProfile(HealthEndpointTest.Profile.class)
class HealthEndpointTest {

    static final int AID = 6001;

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("irontrainer.default-athlete-id", String.valueOf(AID));
        }
    }

    @BeforeEach
    void seed() {
        QuarkusTransaction.requiringNew().run(() -> {
            if (Athlete.findById(AID) == null) {
                Athlete.getEntityManager()
                        .createNativeQuery("INSERT INTO athlete (id) VALUES (" + AID + ")").executeUpdate();
            }
        });
    }

    @Test
    void ingestStoresRecoveryAndReadsItBack() {
        String payload = "{\"data\":{\"metrics\":["
                + "{\"name\":\"heart_rate_variability\",\"units\":\"ms\",\"data\":["
                + "{\"date\":\"2026-07-13 07:00:00 -0400\",\"qty\":55,\"source\":\"com.whoop.app\"},"
                + "{\"date\":\"2026-07-13 08:00:00 -0400\",\"qty\":65,\"source\":\"com.whoop.app\"}]},"
                + "{\"name\":\"resting_heart_rate\",\"units\":\"bpm\",\"data\":["
                + "{\"date\":\"2026-07-13 06:00:00 -0400\",\"qty\":48}]},"
                + "{\"name\":\"body_fat_percentage\",\"units\":\"%\",\"data\":["
                + "{\"date\":\"2026-07-13 06:00:00 -0400\",\"qty\":18.5}]},"
                + "{\"name\":\"body_mass_index\",\"units\":\"count\",\"data\":["
                + "{\"date\":\"2026-07-13 06:00:00 -0400\",\"qty\":22.4}]},"
                + "{\"name\":\"mystery_metric\",\"data\":["
                + "{\"date\":\"2026-07-13 06:00:00 -0400\",\"qty\":1}]}"
                + "]}}";
        given().contentType("application/json").body(payload)
                .when().post("/api/health/ingest")
                .then().statusCode(200)
                .body("ok", is(true))
                .body("days", is(1))
                .body("parsed.records", is(6))   // 2 HRV + 1 RHR + 1 body-fat + 1 BMI + 1 mystery
                .body("parsed.bad_dates", is(0))
                .body("parsed.unknown_metrics[0]", is("mystery_metric"));

        given().when().get("/api/health/recovery?days=5")
                .then().statusCode(200)
                .body("days[0].date", is("2026-07-13"))
                .body("days[0].hrv_ms", is(60.0f))   // (55+65)/2
                .body("days[0].rhr_bpm", is(48.0f))
                // Full persistence round-trip for HRV provenance (bean aydv):
                // entity mapping or serialization dropping `source` fails here.
                .body("days[0].source", is("com.whoop.app"))
                // Body composition round-trip (bean qugv): column/entity/applyFields/read.
                .body("days[0].body_fat_pct", is(18.5f))
                .body("days[0].bmi", is(22.4f));
    }

    @Test
    void malformedJsonReturnsOkFalse() {
        given().contentType("application/json").body("{not valid json")
                .when().post("/api/health/ingest")
                .then().statusCode(200)
                .body("ok", is(false))
                .body("error", is("invalid JSON"))
                .body("days", is(0));
    }

    @Test
    void recoveryReadsWithoutATransaction() {
        String token = "health-recovery-read-token";
        int aid = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "Recovery Reader";
            a.persist();
            DeviceToken t = new DeviceToken();
            t.athleteId = a.id;
            t.name = "d";
            t.tokenHash = BearerAuthFilter.sha256(token);
            t.persist();
            for (String date : new String[] {"2025-02-01", "2025-02-02"}) {
                DailyRecovery r = new DailyRecovery();
                r.athleteId = a.id;
                r.date = date;
                r.updatedAt = date + "T06:00:00+00:00";
                r.sleepH = 7.5;
                r.hrvMs = 61.0;
                r.rhrBpm = 47.0;
                r.source = "com.whoop.app";
                r.persist();
            }
            return a.id;
        });
        try {
            AtomicReference<String> body = new AtomicReference<>();
            DbWork work = DbWork.of(() -> body.set(
                    given().header("Authorization", "Bearer " + token)
                            .when().get("/api/health/recovery?days=1")
                            .then().statusCode(200).extract().asString()));

            org.junit.jupiter.api.Assertions.assertEquals(
                    "{\"days\":[{\"date\":\"2025-02-02\",\"updated_at\":\"2025-02-02T06:00:00+00:00\","
                            + "\"sleep_h\":7.5,\"deep_h\":null,\"rem_h\":null,\"awake_h\":null,"
                            + "\"sleep_start\":null,\"sleep_end\":null,\"hrv_ms\":61.0,\"rhr_bpm\":47.0,"
                            + "\"weight_kg\":null,\"body_fat_pct\":null,\"bmi\":null,\"vo2max\":null,"
                            + "\"respiratory_rate\":null,\"wrist_temp_c\":null,\"hr_recovery_bpm\":null,"
                            + "\"spo2_pct\":null,\"active_energy_kcal\":null,\"exercise_min\":null,"
                            + "\"step_count\":null,\"cycling_ftp_w\":null,\"source\":\"com.whoop.app\"}]}",
                    body.get());
            // The token lookup and the recovery read, with no transaction to end.
            org.junit.jupiter.api.Assertions.assertEquals(new DbWork(2, 0), work);
        } finally {
            QuarkusTransaction.requiringNew().run(() -> {
                DailyRecovery.delete("athleteId", aid);
                DeviceToken.delete("athleteId", aid);
                Athlete.deleteById(aid);
            });
        }
    }
}
