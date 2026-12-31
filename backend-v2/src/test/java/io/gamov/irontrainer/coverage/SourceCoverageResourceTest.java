package io.gamov.irontrainer.coverage;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.readiness.DailyRecovery;
import io.gamov.irontrainer.whoop.WhoopCycle;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import io.restassured.response.ValidatableResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** GET /api/metrics/source-coverage against real rows, with today frozen at 2026-07-14. */
@QuarkusTest
class SourceCoverageResourceTest {

    private static final String TOKEN = "tok-coverage";
    private static final String OTHER = "tok-coverage-other";

    private int me;
    private int other;

    @BeforeEach
    void seed() {
        SourceCoverageResource.clock = Clock.fixed(Instant.parse("2026-07-14T02:00:00Z"), ZoneOffset.UTC);
        QuarkusTransaction.requiringNew().run(() -> {
            me = athlete(TOKEN);
            other = athlete(OTHER);
        });
    }

    @AfterEach
    void cleanUp() {
        SourceCoverageResource.clock = Clock.systemDefaultZone();
        QuarkusTransaction.requiringNew().run(() -> {
            for (int aid : new int[] {me, other}) {
                Activity.delete("athleteId", aid);
                WhoopCycle.delete("athleteId", aid);
                DailyRecovery.delete("athleteId", aid);
                Job.delete("athleteId", aid);
                DeviceToken.delete("athleteId", aid);
                Athlete.deleteById(aid);
            }
        });
    }

    @Test
    void stravaDaysAfterTheLastSyncAreUncheckedAndEarlierEmptyDaysAreNot() {
        write(() -> {
            activity(1, me, "2026-07-05T07:00:00Z", "power", a -> { a.avgPower = 200.0; a.hasPowerMeter = 1; });
            activity(2, me, "2026-07-07T07:00:00Z", "duration", a -> { });
            activity(3, me, "2026-07-08T07:00:00Z", "hr", a -> { a.avgHr = 140.0; a.isDuplicate = 1; });
            activity(4, other, "2026-07-09T07:00:00Z", "hr", a -> { });
            job(me, "sync", "succeeded", "2026-07-11T09:00:00.000000+00:00", null);
            job(me, "sync", "failed", "2026-07-13T09:00:00.000000+00:00", null);
        });
        JsonPath s = source(TOKEN, "?days=11", "strava");

        assertRuns(s, "2026-07-04/before_start", "2026-07-05/recorded", "2026-07-06/none", "2026-07-07/partial",
                "2026-07-08/none", "2026-07-11/unchecked", "2026-07-14/today");
        assertEq(List.of("load_input"), s.getList("runs[3].missing"));
        assertEq("connected", s.getString("connection"));
        assertEq("2026-07-11T09:00:00Z", s.getString("last_sync"));
        assertEq("2026-07-13T09:00:00Z", s.getString("failed_sync"));
        assertEq("2026-07-05", s.getString("first_day"));
        assertEq(2, s.getInt("rows"));
        assertEq(1, count(s, "power", "measured"));
        assertEq(1, count(s, "load_from_duration", "derived"));
    }

    @Test
    void aCheckinCountsAsAStravaSyncOnlyWhenItsSyncWorked() {
        write(() -> {
            activity(1, me, "2026-07-05T07:00:00Z", "pace", a -> { });
            job(me, "checkin", "succeeded", "2026-07-08T09:00:00.000000+00:00", "{\"synced\":{\"fetched\":0}}");
            job(me, "checkin", "succeeded", "2026-07-12T09:00:00.000000+00:00", "{\"synced\":null}");
        });
        JsonPath s = source(TOKEN, "?days=10", "strava");
        assertRuns(s, "2026-07-05/recorded", "2026-07-06/none", "2026-07-08/unchecked", "2026-07-14/today");
        assertEq("2026-07-08T09:00:00Z", s.getString("last_sync"));
    }

    @Test
    void anArchiveImportIsASyncButSaysNothingAboutTheDaysAfterItsLastActivity() {
        write(() -> {
            activity(1, me, "2026-07-05T07:00:00Z", "pace", a -> { });
            job(me, "import", "succeeded", "2026-07-12T09:00:00.000000+00:00", null);
        });
        JsonPath s = source(TOKEN, "?days=10", "strava");
        assertRuns(s, "2026-07-05/recorded", "2026-07-06/unchecked", "2026-07-14/today");
        assertEq("2026-07-12T09:00:00Z", s.getString("last_sync"));
    }

    @Test
    void whoopDaysOutsideEverySyncWindowAreUnchecked() {
        write(() -> {
            cycle(me, "2026-07-01", "api", c -> { });
            cycle(me, "2026-07-02", "api", c -> { c.asleepH = null; c.recoveryScore = null; });
            cycle(me, "2026-07-10", "api", c -> { });
            cycle(me, "2026-07-12", "api", c -> c.cycleEnd = null);
            job(me, "whoop_sync", "succeeded", "2026-07-04T10:00:00.000000+00:00", "{\"from\":\"2026-07-01T00:00:00Z\"}");
            job(me, "whoop_sync", "succeeded", "2026-07-12T10:00:00.000000+00:00", "{\"from\":\"2026-07-09T00:00:00Z\"}");
            job(me, "whoop_sync", "succeeded", "2026-07-13T10:00:00.000000+00:00", "not json");
        });
        JsonPath s = source(TOKEN, "?days=14", "whoop");
        assertRuns(s, "2026-07-01/recorded", "2026-07-02/partial", "2026-07-03/none", "2026-07-04/unchecked",
                "2026-07-09/none", "2026-07-10/recorded", "2026-07-11/none", "2026-07-12/partial",
                "2026-07-13/unchecked", "2026-07-14/today");
        assertEq(List.of("recovery", "sleep"), s.getList("runs[1].missing"));
        assertEq(List.of("strain"), s.getList("runs[7].missing"));
        assertEq("reconnect", s.getString("connection"));
        assertEq(4, count(s, "hrv", "measured"));
        assertEq(3, count(s, "recovery_score", "derived"));
    }

    @Test
    void aWhoopExportCoversTheDaysBetweenItsEnds() {
        write(() -> {
            cycle(me, "2026-07-05", "zip", c -> { });
            cycle(me, "2026-07-08", "zip", c -> { });
        });
        JsonPath s = source(TOKEN, "?days=10", "whoop");
        assertRuns(s, "2026-07-05/recorded", "2026-07-06/none", "2026-07-08/recorded", "2026-07-09/unchecked",
                "2026-07-14/today");
        assertEq("2026-07-08T11:00:00Z", s.getString("last_sync"));
    }

    @Test
    void appleHealthMarksPartialDaysAndNightsWithoutSleepStages() {
        write(() -> {
            recovery(me, "2026-07-09", r -> { r.sleepH = 7.5; r.deepH = 1.0; r.hrvMs = 60.0; r.rhrBpm = 48.0; });
            recovery(me, "2026-07-10", r -> { r.sleepH = 8.0; r.hrvMs = 55.0; r.rhrBpm = 49.0; });
            recovery(me, "2026-07-12", r -> r.stepCount = 9000.0);
        });
        JsonPath s = source(TOKEN, "?days=6", "apple_health");
        assertRuns(s, "2026-07-09/recorded", "2026-07-11/none", "2026-07-12/partial", "2026-07-13/unchecked",
                "2026-07-14/today");
        assertEq(List.of("sleep", "hrv", "resting_hr"), s.getList("runs[2].missing"));
        assertEq("push", s.getString("connection"));
        assertEq("2026-07-12T12:00:00Z", s.getString("last_sync"));
        assertEq(1, count(s, "sleep", "derived"));
        assertEq(1, count(s, "sleep_without_stages", "derived"));
    }

    @Test
    void anAthleteWithoutDataGetsNoGaps() {
        get(OTHER, "").statusCode(200)
                .body("from", equalTo("2026-04-16"))
                .body("to", equalTo("2026-07-14"))
                .body("sources.source", contains("strava", "whoop", "apple_health"))
                .body("sources[0].runs", hasSize(2))
                .body("sources[0].last_sync", nullValue())
                .body("sources[1].counts.none", equalTo(0))
                .body("sources[1].counts.unchecked", equalTo(0));
    }

    @Test
    void theZoneDecidesWhichDayIsToday() {
        get(TOKEN, "?days=1&zone=America/New_York").statusCode(200).body("to", equalTo("2026-07-13"));
        get(TOKEN, "?days=1").statusCode(200).body("to", equalTo("2026-07-14"));
    }

    @Test
    void parametersAreValidated() {
        for (String bad : List.of("?days=0", "?days=366", "?days=x", "?zone=Mars/Base")) {
            get(TOKEN, bad).statusCode(422);
        }
        get(TOKEN, "?days=365&zone=UTC").statusCode(200);
    }

    @Test
    void neverReturnsCredentialsOrJobErrors() {
        write(() -> job(me, "sync", "failed", "2026-07-13T09:00:00.000000+00:00", null));
        get(TOKEN, "").statusCode(200).body(not(containsString("secret-")));
    }

    private static void assertEq(Object expected, Object actual) {
        org.junit.jupiter.api.Assertions.assertEquals(expected, actual);
    }

    private static void assertRuns(JsonPath source, String... expected) {
        List<String> from = source.getList("runs.from");
        List<String> state = source.getList("runs.state");
        List<String> actual = new java.util.ArrayList<>();
        for (int i = 0; i < from.size(); i++) {
            actual.add(from.get(i) + "/" + state.get(i));
        }
        assertEq(List.of(expected), actual);
    }

    private static int count(JsonPath source, String value, String kind) {
        return source.getInt("values.find { it.value == '" + value + "' && it.kind == '" + kind + "' }.count");
    }

    private static JsonPath source(String token, String query, String name) {
        List<String> names = get(token, query).statusCode(200).extract().jsonPath().getList("sources.source");
        return get(token, query).extract().jsonPath().setRootPath("sources[" + names.indexOf(name) + "]");
    }

    private static ValidatableResponse get(String token, String query) {
        return given().header("Authorization", "Bearer " + token)
                .when().get("/api/metrics/source-coverage" + query).then();
    }

    private static void write(Runnable rows) {
        QuarkusTransaction.requiringNew().run(rows);
    }

    private static int athlete(String token) {
        Athlete a = new Athlete();
        a.name = "Coverage";
        a.stravaRefreshToken = "secret-strava";
        a.whoopRefreshToken = "secret-whoop";
        a.whoopReconnectRequired = true;
        a.persist();
        DeviceToken t = new DeviceToken();
        t.athleteId = a.id;
        t.name = "d";
        t.tokenHash = BearerAuthFilter.sha256(token);
        t.persist();
        return a.id;
    }

    private static void activity(long id, int aid, String start, String method, Consumer<Activity> more) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = aid;
        a.sport = "Bike";
        a.startDate = start;
        a.tssMethod = method;
        a.isDuplicate = 0;
        more.accept(a);
        a.persist();
    }

    private static void cycle(int aid, String date, String source, Consumer<WhoopCycle> more) {
        WhoopCycle c = new WhoopCycle();
        c.athleteId = aid;
        c.date = date;
        c.source = source;
        c.cycleEnd = date + " 22:00:00";
        c.recoveryScore = 60.0;
        c.asleepH = 7.0;
        c.dayStrain = 12.0;
        c.hrvRmssdMs = 50.0;
        c.updatedAt = date + "T11:00:00.000000+00:00";
        more.accept(c);
        c.persist();
    }

    private static void recovery(int aid, String date, Consumer<DailyRecovery> more) {
        DailyRecovery r = new DailyRecovery();
        r.athleteId = aid;
        r.date = date;
        r.updatedAt = date + "T12:00:00.000000+00:00";
        more.accept(r);
        r.persist();
    }

    private static void job(int aid, String kind, String status, String finished, String result) {
        Job j = new Job();
        j.athleteId = aid;
        j.kind = kind;
        j.status = status;
        j.finishedAt = finished;
        j.resultJson = result;
        j.error = "failed".equals(status) ? "secret-error" : null;
        j.persist();
    }
}
