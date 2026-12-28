package io.gamov.irontrainer.plan;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** GET /api/plan/compliance — planned-vs-actual per week + recent window,
 * and the same summary in POST /api/plan/reconcile.
 * Byte-parity vs FastAPI is gated by the Python contract test; this pins the
 * per-status math (completed/skipped/planned, matched-activity TSS/hours). */
@QuarkusTest
class ComplianceResourceTest {

    @Test
    void weeksAndRecentReflectStatuses() {
        given().when().post("/api/v2/athletes").then().statusCode(200);
        // All three sessions on one recent date → one week, all inside the 21d window.
        String d = LocalDate.now().minusDays(1).toString();
        QuarkusTransaction.requiringNew().run(() -> {
            Plan p = new Plan();
            p.athleteId = 1;
            p.status = "active";
            p.createdAt = "2026-06-01T10:00:00+00:00";
            p.persist();

            Activity a = new Activity();
            a.id = 999001L;
            a.athleteId = 1;
            a.sport = "Bike";
            a.startDate = d + "T08:00:00+00:00";
            a.isDuplicate = 0;
            a.tss = 55.0;
            a.movingTime = 3600;
            a.persist();

            addWorkout(p.id, d, "completed", 60.0, 3600, 999001L);
            addWorkout(p.id, d, "skipped", 40.0, 3600, null);
            addWorkout(p.id, d, "planned", 50.0, 3600, null);
        });

        given().when().get("/api/plan/compliance").then()
                .statusCode(200)
                // one week bucket, counts by status
                .body("weeks[0].completed", is(1))
                .body("weeks[0].skipped", is(1))
                .body("weeks[0].planned", is(1))
                .body("weeks[0].planned_tss", is(150.0f))   // 60+40+50
                .body("weeks[0].actual_tss", is(55.0f))     // matched activity
                .body("weeks[0].planned_hours", is(3.0f))   // 3×3600s
                .body("weeks[0].actual_hours", is(1.0f))
                // recent window
                .body("recent.window_days", is(21))
                .body("recent.planned_sessions", is(3))
                .body("recent.completed_sessions", is(1))
                .body("recent.skipped_sessions", is(1))
                .body("recent.completion_rate", is(0.33f))  // round(1/3, 2)
                .body("recent.planned_tss", is(150))        // round(150.0) → int
                .body("recent.actual_tss", is(55))
                .body("recent.load_ratio", is(0.37f));      // round(55/150, 2)
    }

    static final String NOTHING_RECENT = "{\"window_days\":21,\"planned_sessions\":0,"
            + "\"completed_sessions\":0,\"skipped_sessions\":0,\"completion_rate\":null,"
            + "\"planned_tss\":0,\"actual_tss\":0,\"load_ratio\":null}";

    @Test
    void noActivePlanIsEmptyWeeksAndNullRecent() {
        String token = newToken();
        QuarkusTransaction.requiringNew().run(() -> {
            int aid = athlete(token);
            int old = plan(aid, "superseded");
            workout(aid, old, "2024-01-01", "completed", 60.0, 3600, null);
        });

        Read read = read(token);

        assertEquals("{\"weeks\":[],\"recent\":null}", read.body);
        // The device token lookup and the plan lookup.
        assertEquals(2, read.statements);
    }

    @Test
    void activePlanWithoutWorkoutsIsEmptyWeeksAndARecentOfZeros() {
        String token = newToken();
        QuarkusTransaction.requiringNew().run(() -> {
            int aid = athlete(token);
            plan(aid, "active");
            activity(970_000_000L + aid * 100L, aid, 55.0, 3600, 0);
        });

        Read read = read(token);

        assertEquals("{\"weeks\":[],\"recent\":" + NOTHING_RECENT + "}", read.body);
        // Token, plan and workouts: with nothing matched there are no activities to read.
        assertEquals(3, read.statements);
    }

    @Test
    void onlyMatchedNonDuplicateActivitiesOfTheAthleteCountAsActual() {
        String token = newToken();
        QuarkusTransaction.requiringNew().run(() -> {
            int aid = athlete(token);
            int other = athlete(newToken());
            int planId = plan(aid, "active");
            long id = 970_000_000L + aid * 100L;
            activity(id + 1, aid, 55.5, 3600, 0);
            activity(id + 2, aid, 99.0, 7200, 1);
            activity(id + 3, aid, null, null, null);
            activity(id + 4, other, 500.0, 36000, 0);
            activity(id + 5, aid, 300.0, 18000, 0);

            workout(aid, planId, "2024-01-01", "completed", 60.0, 3600, id + 1);
            workout(aid, planId, "2024-01-02", "completed", 40.0, 1800, id + 2);
            workout(aid, planId, "2024-01-03", "skipped", 50.0, 3600, null);
            workout(aid, planId, "2024-01-04", "planned", null, null, null);
            workout(aid, planId, "2024-01-05", "completed", 30.0, 1800, id + 3);
            workout(aid, planId, "2024-01-06", "completed", 20.0, 1800, id + 4);
            workout(aid, planId, "2024-01-07", "completed", 10.0, 1080, null);
            workout(aid, planId, "2024-01-08", "completed", 70.0, 5400, id + 1);
        });

        Read read = read(token);

        // Week one counts only the first match: the others are a duplicate, an activity
        // with no load, another athlete's activity and no match at all.
        assertEquals("{\"weeks\":["
                + "{\"week_start\":\"2024-01-01\",\"planned_tss\":210.0,\"actual_tss\":55.5,"
                + "\"planned_hours\":3.8,\"actual_hours\":1.0,\"completed\":5,\"skipped\":1,\"planned\":1},"
                + "{\"week_start\":\"2024-01-08\",\"planned_tss\":70.0,\"actual_tss\":55.5,"
                + "\"planned_hours\":1.5,\"actual_hours\":1.0,\"completed\":1,\"skipped\":0,\"planned\":0}],"
                + "\"recent\":" + NOTHING_RECENT + "}", read.body);
        // Token, plan, workouts and the matched activities, read as rows.
        assertEquals(4, read.statements);
        assertEquals(0, read.workoutEntities);
        assertEquals(0, read.activityEntities);
    }

    @Test
    void reconcileSummarisesOnlyTheMatchedActivitiesAndLoadsTheHistoryOnce() {
        String token = newToken();
        String d = LocalDate.now().minusDays(2).toString();
        QuarkusTransaction.requiringNew().run(() -> {
            int aid = athlete(token);
            int other = athlete(newToken());
            int planId = plan(aid, "active");
            long id = 970_000_000L + aid * 100L;
            activity(id + 1, aid, 55.0, 3600, 0, d);
            activity(id + 2, aid, 99.0, 7200, 1, d);
            activity(id + 3, other, 500.0, 36000, 0, d);
            activity(id + 4, aid, 300.0, 18000, 0, "2024-01-01");
            activity(id + 5, aid, 300.0, 18000, null, "2024-01-02");

            workout(aid, planId, d, "Bike", "planned", 60.0, 3600, null);
            workout(aid, planId, d, "Bike", "planned", 40.0, 3600, null);
            // Reconcile leaves Strength as it is, so these keep a match that must count as zero.
            workout(aid, planId, d, "Strength", "completed", 50.0, 3600, id + 2);
            workout(aid, planId, d, "Strength", "completed", 50.0, 3600, id + 3);
        });

        Read read = read(token, "POST", "/api/plan/reconcile?use_llm=false");

        assertEquals("{\"matched\":{\"completed\":1,\"skipped\":1,\"upcoming\":0},"
                + "\"compliance\":{\"window_days\":21,\"planned_sessions\":4,\"completed_sessions\":3,"
                + "\"skipped_sessions\":1,\"completion_rate\":0.75,\"planned_tss\":200,\"actual_tss\":55,"
                + "\"load_ratio\":0.28},"
                + "\"weeks_replanned\":[],\"replanned\":[],\"form_flag\":\"unknown\"}", read.body);
        // The matching reads the athlete's three non-duplicate activities; the summary adds none.
        assertEquals(3, read.activityEntities);
        assertEquals(4, read.workoutEntities);
    }

    private record Read(String body, long statements, long workoutEntities, long activityEntities) {}

    private static Read read(String token) {
        return read(token, "GET", "/api/plan/compliance");
    }

    /** One request, with the statements it ran and the entities Hibernate loaded for it. */
    private static Read read(String token, String method, String path) {
        Statistics stats = Athlete.getEntityManager().getEntityManagerFactory()
                .unwrap(SessionFactory.class).getStatistics();
        boolean before = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            stats.clear();
            String body = given().header("Authorization", "Bearer " + token)
                    .when().request(method, path)
                    .then().statusCode(200).extract().asString();
            return new Read(body, stats.getPrepareStatementCount(),
                    stats.getEntityStatistics(PlannedWorkout.class.getName()).getLoadCount(),
                    stats.getEntityStatistics(Activity.class.getName()).getLoadCount());
        } finally {
            stats.setStatisticsEnabled(before);
        }
    }

    private static String newToken() {
        return "tok-" + UUID.randomUUID();
    }

    private static int athlete(String token) {
        Athlete a = new Athlete();
        a.name = "Compliance";
        a.persist();
        DeviceToken t = new DeviceToken();
        t.athleteId = a.id;
        t.name = "d";
        t.tokenHash = BearerAuthFilter.sha256(token);
        t.persist();
        return a.id;
    }

    private static int plan(int athleteId, String status) {
        Plan p = new Plan();
        p.athleteId = athleteId;
        p.status = status;
        p.createdAt = "2024-01-01T10:00:00+00:00";
        p.persist();
        return p.id;
    }

    private static void activity(long id, int athleteId, Double tss, Integer movingTime, Integer isDuplicate) {
        activity(id, athleteId, tss, movingTime, isDuplicate, "2024-01-01");
    }

    private static void activity(long id, int athleteId, Double tss, Integer movingTime, Integer isDuplicate,
                                 String date) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = athleteId;
        a.sport = "Bike";
        a.startDate = date + "T08:00:00+00:00";
        a.tss = tss;
        a.movingTime = movingTime;
        a.isDuplicate = isDuplicate;
        a.persist();
    }

    private static void workout(int athleteId, int planId, String date, String status,
                                Double plannedTss, Integer durationS, Long matchedId) {
        workout(athleteId, planId, date, "Bike", status, plannedTss, durationS, matchedId);
    }

    private static void workout(int athleteId, int planId, String date, String sport, String status,
                                Double plannedTss, Integer durationS, Long matchedId) {
        PlannedWorkout w = new PlannedWorkout();
        w.athleteId = athleteId;
        w.planId = planId;
        w.date = date;
        w.sport = sport;
        w.title = "Endurance ride";
        w.status = status;
        w.plannedTss = plannedTss;
        w.durationS = durationS;
        w.matchedActivityId = matchedId;
        w.createdAt = "2024-01-01T10:00:00+00:00";
        w.persist();
    }

    private static void addWorkout(int planId, String date, String status,
                                   double plannedTss, int durationS, Long matchedId) {
        PlannedWorkout w = new PlannedWorkout();
        w.athleteId = 1;
        w.planId = planId;
        w.date = date;
        w.sport = "Bike";
        w.status = status;
        w.plannedTss = plannedTss;
        w.durationS = durationS;
        w.matchedActivityId = matchedId;
        w.createdAt = "2026-06-01T10:00:00+00:00";
        w.persist();
    }
}
