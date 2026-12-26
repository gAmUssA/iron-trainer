package io.gamov.irontrainer.app;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import io.gamov.irontrainer.DbWork;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.auth.SessionCookie;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The app-level tail ported from FastAPI: /api/health, /api/status, /api/me,
 * /api/auth/logout, /api/athlete. */
@QuarkusTest
class StatusEndpointsTest {

    private static final String TOKEN = "status-endpoints-read-token";

    private Integer seededAthlete;

    @AfterEach
    void removeSeededAthlete() {
        if (seededAthlete != null) {
            QuarkusTransaction.requiringNew().run(() -> {
                DeviceToken.delete("athleteId", seededAthlete);
                Athlete.deleteById(seededAthlete);
            });
            seededAthlete = null;
        }
    }

    /** An athlete with every profile and race field set, reachable by TOKEN. */
    private void seedAthlete() {
        seededAthlete = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "Read Only";
            a.stravaAthleteId = 77001L;
            a.ftp = 250.0;
            a.thresholdHr = 165;
            a.maxHr = 185;
            a.thresholdPaceRun = 300.0;
            a.cssSwim = 95.0;
            a.weeklyHoursTarget = 9.5;
            a.bodyWeightKg = 72.5;
            a.gelCarbG = 25.0;
            a.sweatRateLH = 0.8;
            a.giTolerance = "normal";
            a.updatedAt = "2025-03-04T05:06:07+00:00";
            a.stravaRefreshToken = "refresh";
            a.raceName = "Test Race";
            a.raceDate = "2025-09-26";
            a.raceDistance = "70.3";
            a.persist();
            DeviceToken t = new DeviceToken();
            t.athleteId = a.id;
            t.name = "d";
            t.tokenHash = BearerAuthFilter.sha256(TOKEN);
            t.persist();
            return a.id;
        });
    }

    /** GET as the seeded athlete must return exactly this body, using only the
     * token lookup and the athlete read, with no transaction to end. */
    private static void assertReadOnlyGet(String path, String expectedBody) {
        AtomicReference<String> body = new AtomicReference<>();
        DbWork work = DbWork.of(() -> body.set(
                given().header("Authorization", "Bearer " + TOKEN)
                        .when().get(path)
                        .then().statusCode(200).extract().asString()));
        org.junit.jupiter.api.Assertions.assertEquals(expectedBody, body.get(), path);
        org.junit.jupiter.api.Assertions.assertEquals(new DbWork(2, 0), work, path);
    }

    @Test
    void statusReadsTheAthleteWithoutATransaction() {
        seedAthlete();
        assertReadOnlyGet("/api/status",
                "{\"version\":\"0.1.0\","
                        + "\"race\":{\"name\":\"Test Race\",\"date\":\"2025-09-26\",\"distance\":\"70.3\"},"
                        + "\"strava_configured\":true,\"anthropic_configured\":false,"
                        + "\"auth_required\":false,\"authenticated\":true,\"athlete_id\":" + seededAthlete + "}");
    }

    @Test
    void meReadsTheAthleteWithoutATransaction() {
        seedAthlete();
        assertReadOnlyGet("/api/me",
                "{\"authenticated\":true,\"auth_required\":false,"
                        + "\"athlete\":{\"name\":\"Read Only\",\"strava_athlete_id\":77001}}");
    }

    @Test
    void athleteProfileReadsTheAthleteWithoutATransaction() {
        seedAthlete();
        assertReadOnlyGet("/api/athlete",
                "{\"connected\":true,\"profile\":{\"strava_athlete_id\":77001,\"name\":\"Read Only\","
                        + "\"ftp\":250.0,\"threshold_hr\":165,\"max_hr\":185,\"threshold_pace_run\":300.0,"
                        + "\"css_swim\":95.0,\"weekly_hours_target\":9.5,\"body_weight_kg\":72.5,"
                        + "\"gel_carb_g\":25.0,\"sweat_rate_l_h\":0.8,\"gi_tolerance\":\"normal\","
                        + "\"updated_at\":\"2025-03-04T05:06:07+00:00\"}}");
    }

    @Test
    void healthLiveness() {
        given().when().get("/api/health")
                .then().statusCode(200)
                .body("status", is("ok"))
                .body("version", is("0.1.0"))
                .body("$", org.hamcrest.Matchers.not(hasKey("database")));
    }

    @Test
    void healthDeepChecksDb() {
        given().when().get("/api/health?deep=1")
                .then().statusCode(200)
                .body("status", is("ok"))
                .body("database", is("ok"));
    }

    @Test
    void statusShape() {
        given().when().get("/api/status")
                .then().statusCode(200)
                .body("version", is("0.1.0"))
                .body("race", hasKey("name"))
                .body("race", hasKey("date"))
                .body("race", hasKey("distance"))
                .body("strava_configured", instanceOf(Boolean.class))
                .body("anthropic_configured", instanceOf(Boolean.class))
                .body("auth_required", instanceOf(Boolean.class))
                .body("authenticated", instanceOf(Boolean.class))
                .body("$", hasKey("athlete_id"));
    }

    @Test
    void meShape() {
        given().when().get("/api/me")
                .then().statusCode(200)
                .body("authenticated", instanceOf(Boolean.class))
                .body("auth_required", instanceOf(Boolean.class))
                .body("$", hasKey("athlete"));
    }

    @Test
    void athleteProfileShape() {
        given().when().get("/api/athlete")
                .then().statusCode(200)
                .body("connected", instanceOf(Boolean.class))
                .body("profile", hasKey("ftp"))
                .body("profile", hasKey("gi_tolerance"))
                .body("profile", hasKey("updated_at"))
                .body("profile", hasKey("strava_athlete_id"));
    }

    @Test
    void logoutWithoutSessionSetsNoCookie() {
        Response r = given().when().post("/api/auth/logout")
                .then().statusCode(200)
                .body("ok", is(true))
                .extract().response();
        // Bearer/no-session client → Starlette (and we) emit no Set-Cookie.
        org.hamcrest.MatcherAssert.assertThat(r.getHeader("Set-Cookie"), nullValue());
    }

    @Test
    void logoutWithValidSessionDeletesCookie() {
        // A valid, non-empty signed session (test-secret-key) → the delete cookie.
        String cookie = SessionCookie.sign(Map.of("athlete_id", 1), "test-secret-key");
        given().cookie("session", cookie).when().post("/api/auth/logout")
                .then().statusCode(200)
                .body("ok", is(true))
                .header("Set-Cookie", allOf(
                        containsString("session=null"),
                        containsString("expires=Thu, 01 Jan 1970")));
    }

    @Test
    void logoutWithGarbageSessionSetsNoCookie() {
        // An undecodable cookie is treated as no session (Starlette parity) → no cookie.
        Response r = given().cookie("session", "not-a-valid-signed-cookie")
                .when().post("/api/auth/logout")
                .then().statusCode(200).body("ok", is(true))
                .extract().response();
        org.hamcrest.MatcherAssert.assertThat(r.getHeader("Set-Cookie"), nullValue());
    }
}
