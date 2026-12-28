package io.gamov.irontrainer.admin;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gamov.irontrainer.DbWork;
import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.jobs.Job;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.panache.common.Sort;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Admin users view (bean y8b2): guard, token-leak protection, and detail
 * behavior (fields, counts, grouped last-job-per-kind, recent-10, 404). Test
 * profile sets irontrainer.admin-password=test-admin-pw + a fixed session secret. */
@QuarkusTest
class AdminUsersResourceTest {

    // Distinct sentinels so a leak under ANY key (not just the known token keys) is caught.
    static final String ACCESS_SENTINEL = "SENTINEL-ACCESS-a1b2c3";
    static final String REFRESH_SENTINEL = "SENTINEL-REFRESH-d4e5f6";
    // @BeforeEach runs per test and QuarkusTest shares the DB, so strava/apple ids
    // must be unique across seeds to avoid the athlete unique-index collisions.
    static final AtomicLong STRAVA_SEQ = new AtomicLong(900000);
    static final AtomicLong ACTIVITY_SEQ = new AtomicLong(77_000_000_000L);

    @Inject
    ObjectMapper json;

    int athleteId;

    @BeforeEach
    void seed() {
        AtomicInteger idHolder = new AtomicInteger();
        QuarkusTransaction.requiringNew().run(() -> {
            Athlete a = new Athlete();
            a.name = "Sentinel User";
            a.stravaAthleteId = STRAVA_SEQ.incrementAndGet();
            a.stravaAccessToken = ACCESS_SENTINEL;
            a.stravaRefreshToken = REFRESH_SENTINEL;
            a.appleUserId = "apple-sentinel-" + java.util.UUID.randomUUID();
            a.persist();
            idHolder.set(a.id);

            // A rarely-run kind, inserted first → lowest id (its last run falls
            // outside the 10 newest jobs). The group-by must still surface it.
            job(a.id, "strava_gdpr", "succeeded");
            // 12 runs of a frequent kind, inserted after → higher ids; 2 failed.
            for (int i = 0; i < 12; i++) {
                job(a.id, "strava_sync", i < 2 ? "failed" : "succeeded");
            }
        });
        athleteId = idHolder.get();
    }

    static void job(int athleteId, String kind, String status) {
        Job j = new Job();
        j.athleteId = athleteId;
        j.kind = kind;
        j.status = status;
        j.createdAt = "2026-08-08T00:00:00";
        j.finishedAt = "2026-08-08T00:00:01";
        j.persist();
    }

    /** Login and return the "admin_session=..." cookie pair. */
    static String adminCookie() {
        String setCookie = given().contentType("application/json").body("{\"password\":\"test-admin-pw\"}")
                .when().post("/api/admin/login")
                .then().statusCode(200)
                .extract().header("Set-Cookie");
        return setCookie.split(";", 2)[0];
    }

    @Test
    void usersRequiresAdminSession() {
        given().when().get("/api/admin/users").then().statusCode(401);
        given().when().get("/api/admin/users/" + athleteId).then().statusCode(401);
    }

    @Test
    void usersListHidesTokens() {
        String body = given().header("Cookie", adminCookie())
                .when().get("/api/admin/users")
                .then().statusCode(200)
                .body("users", notNullValue())
                .extract().asString();
        assert !body.contains(ACCESS_SENTINEL) : "admin users list leaked the access token";
        assert !body.contains(REFRESH_SENTINEL) : "admin users list leaked the refresh token";
    }

    @Test
    void usersListIsTheSameJsonAsPerUserCountsOnMixedData() throws JsonProcessingException {
        int empty = athlete("No rows", 0, 0, 0);
        int activitiesOnly = athlete("Activities only", 3, 0, 0);
        int jobsOnly = athlete("Jobs only", 0, 4, 0);
        int allFailed = athlete("All failed", 1, 2, 2);
        int mixed = athlete(null, 2, 5, 1);

        Response response = given().header("Cookie", adminCookie()).when().get("/api/admin/users");
        response.then().statusCode(200);

        assertEquals(json.writeValueAsString(Map.of("users", perUserReference())), response.asString());
        List<Map<String, Object>> users = response.jsonPath().getList("users");
        assertCounts(users, empty, 0, 0, 0);
        assertCounts(users, activitiesOnly, 3, 0, 0);
        assertCounts(users, jobsOnly, 0, 4, 0);
        assertCounts(users, allFailed, 1, 2, 2);
        assertCounts(users, mixed, 2, 5, 1);
        assertCounts(users, athleteId, 0, 13, 2);
    }

    @Test
    void usersListStatementCountStaysFlatAsUsersGrow() {
        String cookie = adminCookie();
        DbWork few = DbWork.of(() -> given().header("Cookie", cookie)
                .when().get("/api/admin/users").then().statusCode(200));
        for (int i = 0; i < 20; i++) {
            athlete("Extra " + i, i % 3, i % 4, i % 2);
        }
        DbWork many = DbWork.of(() -> given().header("Cookie", cookie)
                .when().get("/api/admin/users").then().statusCode(200));

        assertEquals(3, few.statements());
        assertEquals(3, many.statements());
    }

    /** The list as one count query per user and number, the way the endpoint first computed it. */
    static List<Map<String, Object>> perUserReference() {
        return QuarkusTransaction.requiringNew().call(() -> {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Athlete a : Athlete.<Athlete>listAll(Sort.by("id"))) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", a.id);
                m.put("name", a.name);
                m.put("strava_athlete_id", a.stravaAthleteId);
                m.put("connected", a.stravaRefreshToken != null && !a.stravaRefreshToken.isEmpty());
                m.put("apple_linked", a.appleUserId != null && !a.appleUserId.isEmpty());
                m.put("activities", Activity.count("athleteId", a.id));
                m.put("jobs", Job.count("athleteId", a.id));
                m.put("failed_jobs", Job.count("athleteId = ?1 and status = ?2", a.id, "failed"));
                out.add(m);
            }
            return out;
        });
    }

    static void assertCounts(List<Map<String, Object>> users, int id, int activities, int jobs, int failed) {
        Map<String, Object> row = users.stream().filter(u -> u.get("id").equals(id)).findFirst().orElseThrow();
        assertEquals(List.of(activities, jobs, failed),
                List.of(row.get("activities"), row.get("jobs"), row.get("failed_jobs")));
    }

    /** An athlete without Strava or Apple login; the first `failed` of its jobs are failed. */
    static int athlete(String name, int activities, int jobs, int failed) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = name;
            a.persist();
            for (int i = 0; i < activities; i++) {
                Activity act = new Activity();
                act.id = ACTIVITY_SEQ.incrementAndGet();
                act.athleteId = a.id;
                act.sport = "Run";
                act.startDate = "2026-08-0" + (i + 1) + "T06:00:00Z";
                act.persist();
            }
            for (int i = 0; i < jobs; i++) {
                job(a.id, "strava_sync", i < failed ? "failed" : "succeeded");
            }
            return a.id;
        });
    }

    @Test
    void userDetailReportsFieldsAndHidesTokens() {
        String body = given().header("Cookie", adminCookie())
                .when().get("/api/admin/users/" + athleteId)
                .then().statusCode(200)
                .body("connected", equalTo(true))        // has a refresh token
                .body("apple_linked", equalTo(true))      // has an apple id
                .body("counts.jobs", equalTo(13))
                .body("recent_jobs", hasSize(10))          // capped at 10 of 13
                // group-by keeps the rarely-run kind even though its run is older
                // than the 10 most recent jobs.
                .body("last_sync.strava_gdpr", notNullValue())
                .body("last_sync.strava_sync", notNullValue())
                .extract().asString();
        assert !body.contains(ACCESS_SENTINEL) : "admin user detail leaked the access token";
        assert !body.contains(REFRESH_SENTINEL) : "admin user detail leaked the refresh token";
    }

    @Test
    void userDetailUnknownIdIs404() {
        given().header("Cookie", adminCookie())
                .when().get("/api/admin/users/999999")
                .then().statusCode(404);
    }
}
