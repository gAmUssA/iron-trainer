package io.gamov.irontrainer.dashboards;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.activity.ActivityHrDrift;
import io.gamov.irontrainer.activity.SessionHalves;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.plan.Plan;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** GET /api/metrics/execution-quality against real rows: whose sessions and which plan it reads. */
@QuarkusTest
class ExecutionQualityResourceTest {

    private static final String STEPS = "[{\"type\":\"steady\",\"duration_s\":3000,\"target\":"
            + "{\"type\":\"pace\",\"unit\":\"sec_per_km\",\"low\":290,\"high\":310}}]";

    private String token;
    private String emptyToken;

    @BeforeEach
    void seed() {
        token = "tok-" + java.util.UUID.randomUUID();
        emptyToken = "tok-" + java.util.UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            int me = athlete(token, 160);
            int other = athlete(emptyToken, null);
            long id = 890_000_000L + me * 100L;
            run(id + 1, me, "2024-01-02T07:00:00Z", 136.0, 0);
            run(id + 2, me, "2024-01-03T07:00:00Z", 136.0, 1);      // duplicate
            run(id + 3, me, "2024-01-04T07:00:00Z", 158.0, 0);
            run(id + 4, other, "2024-01-04T07:00:00Z", 136.0, 0);

            int old = plan(me, "superseded");
            workout(me, old, "2024-01-01", "tempo", null, "skipped");
            int active = plan(me, "active");
            workout(me, active, "2024-01-02", "endurance", id + 1, "completed");
            workout(me, active, "2024-01-04", "threshold", id + 3, "completed");
            workout(me, active, "2024-01-06", "threshold", null, "skipped");
            plan(other, "superseded");
        });
    }

    @Test
    void readsTheAthletesOwnSessionsAndActivePlan() {
        get(token, "?days=0").statusCode(200)
                .body("window_days", equalTo(0))
                .body("hr_basis", equalTo("lthr"))
                .body("aerobic_pace.available", equalTo(true))
                .body("aerobic_pace.runs_total", equalTo(2))
                .body("aerobic_pace.runs_used", equalTo(1))
                .body("aerobic_pace.weeks[0].week_start", equalTo("2024-01-01"))
                .body("aerobic_pace.weeks[0].pace", equalTo(300.0f))
                .body("aerobic_pace.weeks[1].pace", nullValue())
                .body("easy_days.easy", equalTo(1))
                .body("easy_days.too_hard", equalTo(0))
                .body("key_sessions.on_target", equalTo(1))
                .body("key_sessions.skipped", equalTo(1))
                .body("key_sessions.recent", hasSize(2))
                .body("hr_drift.available", equalTo(false))
                .body("hr_drift.reason", equalTo("no_sessions"));
    }

    @Test
    void driftUsesTheAthletesOwnMeasurementOfTheRecordingThatIsKept() {
        QuarkusTransaction.requiringNew().run(() -> {
            int me = athleteOf(token);
            int other = athleteOf(emptyToken);
            long id = 895_000_000L + me * 100L;
            longRun(id, me, "2024-02-01T07:00:00Z", 0);
            longRun(id + 1, me, "2024-02-01T07:00:20Z", 1);
            longRun(id, other, "2024-02-01T07:00:00Z", 0);
            Activity.flush();
            SessionHalves drifted = new SessionHalves("Run", 6000, null, 140.0, 154.0, 3.0, 3.0);
            ActivityHrDrift.save(me, Map.of(id, drifted, id + 1, drifted));
        });
        get(token, "?days=0").statusCode(200)
                .body("hr_drift.available", equalTo(true))
                .body("hr_drift.long_sessions", equalTo(1))
                .body("hr_drift.drifted", equalTo(1))
                .body("hr_drift.recent[0].result", equalTo("drifted"))
                .body("hr_drift.recent[0].reason", nullValue())
                .body("hr_drift.recent[0].drift_pct", equalTo(9.1f))
                .body("hr_drift.recent[0].hr_first", equalTo(140))
                .body("hr_drift.recent[0].hr_second", equalTo(154));
        get(emptyToken, "?days=0").statusCode(200)
                .body("hr_drift.available", equalTo(false))
                .body("hr_drift.long_sessions", equalTo(1))
                .body("hr_drift.reason", equalTo("no_session_files"));
    }

    @Test
    void anAthleteWithoutDataGetsReasonsNotErrors() {
        get(emptyToken, "").statusCode(200)
                .body("window_days", equalTo(180))
                .body("hr_basis", nullValue())
                .body("aerobic_pace.reason", equalTo("no_hr_zones"))
                .body("easy_days.reason", equalTo("no_hr_zones"))
                .body("key_sessions.reason", equalTo("no_plan"));
    }

    @Test
    void windowIsValidated() {
        get(token, "?days=-1").statusCode(422);
        get(token, "?days=3661").statusCode(422);
        get(token, "?days=x").statusCode(422);
        get(token, "?days=3660").statusCode(200);
    }

    private static ValidatableResponse get(String bearer, String query) {
        return given().header("Authorization", "Bearer " + bearer)
                .when().get("/api/metrics/execution-quality" + query).then();
    }

    private static int athlete(String bearer, Integer thresholdHr) {
        Athlete a = new Athlete();
        a.name = "Execution";
        a.thresholdHr = thresholdHr;
        a.persist();
        DeviceToken t = new DeviceToken();
        t.athleteId = a.id;
        t.name = "d";
        t.tokenHash = BearerAuthFilter.sha256(bearer);
        t.persist();
        return a.id;
    }

    private static void run(long id, int athleteId, String startDate, double hr, int duplicate) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = athleteId;
        a.sport = "Run";
        a.startDate = startDate;
        a.name = "Run " + id;
        a.movingTime = 3000;
        a.distance = 10_000.0;
        a.avgHr = hr;
        a.isDuplicate = duplicate;
        a.persist();
    }

    private static void longRun(long id, int athleteId, String startDate, int duplicate) {
        run(id, athleteId, startDate, 147.0, duplicate);
        Activity a = Activity.findById(new Activity.PK(athleteId, id));
        a.movingTime = 6000;
        a.distance = 18_000.0;
    }

    private static int athleteOf(String bearer) {
        return DeviceToken.<DeviceToken>find("tokenHash", BearerAuthFilter.sha256(bearer)).firstResult().athleteId;
    }

    private static int plan(int athleteId, String status) {
        Plan p = new Plan();
        p.athleteId = athleteId;
        p.raceName = "T";
        p.raceDate = "2024-06-02";
        p.status = status;
        p.weeksJson = "[]";
        p.persist();
        return p.id;
    }

    private static void workout(int athleteId, int planId, String date, String intensity, Long done, String status) {
        PlannedWorkout w = new PlannedWorkout();
        w.athleteId = athleteId;
        w.planId = planId;
        w.date = date;
        w.sport = "Run";
        w.title = intensity;
        w.intensity = intensity;
        w.structureJson = STEPS;
        w.status = status;
        w.matchedActivityId = done;
        w.persist();
    }
}
