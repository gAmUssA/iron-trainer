package io.gamov.irontrainer.strava;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.jobs.JobRunner;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.plan.Plan;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A background sync reports its result with the device names already stored, and a
 * `dedup` job looks the missing ones up afterwards. */
@QuarkusTest
@QuarkusTestResource(value = FakeStrava.class, restrictToAnnotatedClass = true)
class StravaNamesLaterTest {

    private static final Duration LIMIT = Duration.ofSeconds(30);
    private static final int DEFAULT_ATHLETE = 1;
    private static final long IDS_PER_ATHLETE = 1_000;
    // Offsets of the recordings that every athlete's fixture holds.
    private static final int RIDE_POWER = 1, RIDE_EDGE = 2, RUN_LONG = 3, RUN_WATCH = 4, SWIM = 5;

    FakeStrava strava;

    @Inject
    StravaSync sync;

    @Inject
    DedupService dedup;

    @Inject
    JobRunner jobs;

    private final List<Integer> athletes = new ArrayList<>();

    @BeforeEach
    void openTheGate() {
        strava.gate = new CountDownLatch(0);
        strava.lookups.clear();
    }

    @AfterEach
    void removeAthletes() {
        strava.gate.countDown();
        for (int aid : athletes) {
            awaitIdle(aid);
            QuarkusTransaction.requiringNew().run(() -> {
                PlannedWorkout.delete("athleteId", aid);
                Plan.delete("athleteId", aid);
                Job.delete("athleteId", aid);
                Activity.delete("athleteId", aid);
                MetricDaily.delete("athleteId", aid);
                Athlete.update("ftp = null, thresholdHr = null, maxHr = null, thresholdPaceRun = null,"
                        + " cssSwim = null, weeklyHoursTarget = null, stravaRefreshToken = null where id = ?1", aid);
            });
        }
    }

    @Test
    void theEndpointAnswersBeforeTheNamesAndListsTheLookupsAsADedupJob() {
        connect(DEFAULT_ATHLETE);
        strava.gate = new CountDownLatch(1);

        int syncJob = given().when().post("/api/strava/sync?full=true&async=1")
                .then().statusCode(200).extract().path("job.id");
        awaitStatus(syncJob, "succeeded");

        Map<String, Object> result = given().get("/api/jobs/" + syncJob).then().extract().path("result");
        assertEquals(5, result.get("fetched"));
        assertEquals(2, result.get("duplicates_removed"));
        assertEquals(4, result.get("device_remaining"));
        int lookups = given().get("/api/jobs/summary").then().extract().path("active.dedup.id");

        // Pressing "Re-run de-dup" now joins the running lookups.
        Map<String, Object> joined = given().when().post("/api/strava/dedup?async=1")
                .then().statusCode(200).extract().path("job");
        assertEquals(lookups, joined.get("id"));
        assertEquals(true, joined.get("already_running"));

        strava.gate.countDown();
        awaitStatus(lookups, "succeeded");
        Map<String, Object> names = given().get("/api/jobs/" + lookups).then().extract().path("result");
        assertEquals(Map.of("clusters", 2, "duplicates", 2, "device_fetched", 4, "device_remaining", 0,
                "metrics_days", result.get("metrics_days")), names);
        assertEquals(4, strava.lookups.size());
    }

    @Test
    void theFinalStateEqualsASyncThatWaitsForTheNames() {
        int waits = connect(newAthlete());
        int later = connect(newAthlete());

        sync.runSync(waits, true);
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(later, true);
        List<String> provisional = state(later);
        strava.gate.countDown();
        awaitIdle(later);

        assertEquals(state(waits), state(later));
        assertNotEquals(provisional, state(later), "the names must matter in this fixture");
        assertEquals("Edge 840", activity(later, RIDE_EDGE).deviceName);
        assertEquals(0, activity(later, RIDE_EDGE).isDuplicate);
        assertEquals(1, activity(later, RIDE_POWER).isDuplicate);
    }

    @Test
    void aThresholdEditedDuringTheLookupsIsKept() {
        int aid = connect(newAthlete());
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(aid, true);
        QuarkusTransaction.requiringNew().run(() -> Athlete.<Athlete>findById(aid).ftp = 301.0);
        Double pace = athlete(aid).thresholdPaceRun;

        strava.gate.countDown();
        awaitIdle(aid);

        assertEquals(301.0, athlete(aid).ftp);
        assertEquals(pace, athlete(aid).thresholdPaceRun);
        assertEquals(1, activity(aid, RIDE_POWER).isDuplicate);
    }

    @Test
    void namesThatChangeNothingRewriteNothing() {
        int aid = connect(newAthlete());
        strava.devices.put(id(aid, RIDE_EDGE), FakeStrava.NO_DEVICE);
        strava.devices.put(id(aid, RUN_WATCH), "Forerunner 965");
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(aid, true);
        List<?> before = metricRowVersions(aid);

        strava.gate.countDown();
        awaitIdle(aid);

        assertEquals("Forerunner 965", activity(aid, RUN_WATCH).deviceName);
        assertEquals(before, metricRowVersions(aid));
    }

    @Test
    void aWorkoutMatchedDuringTheLookupsFollowsTheKeptRecording() {
        int aid = connect(newAthlete());
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(aid, true);
        int ride = matchedWorkout(aid, RIDE_POWER);
        int swim = matchedWorkout(aid, SWIM);
        // The same Strava id under another athlete must not decide this one's match.
        int other = newAthlete();
        athletes.add(other);
        QuarkusTransaction.requiringNew().run(() -> {
            Activity a = new Activity();
            a.id = id(aid, RIDE_POWER);
            a.athleteId = other;
            a.sport = "Bike";
            a.startDate = "2026-06-01T08:00:00Z";
            a.primaryId = id(aid, SWIM);
            a.persist();
        });

        strava.gate.countDown();
        awaitIdle(aid);

        assertEquals(id(aid, RIDE_EDGE), match(ride));
        assertEquals(id(aid, SWIM), match(swim));
    }

    @Test
    void aSecondSyncDuringTheLookupsGetsItsNamesFromTheSameJob() {
        int aid = connect(newAthlete());
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(aid, true);
        await().atMost(LIMIT).until(() -> !strava.lookups.isEmpty());
        List<Map<String, Object>> fresh = List.of(
                ride(id(aid, 11), 1, "18:00", 4000, true), ride(id(aid, 12), 1, "18:01", 3900, false));
        strava.activities.put(token(aid), fresh);
        strava.devices.put(id(aid, 12), "Edge 840");

        Map<String, Object> second = sync.runSyncNamesLater(aid, false);
        assertEquals(6, second.get("device_remaining"));
        strava.gate.countDown();
        awaitIdle(aid);

        assertEquals(1, jobCount(aid));
        assertEquals(1, activity(aid, 11).isDuplicate);
        assertEquals(0, activity(aid, 12).isDuplicate);
    }

    @Test
    void aSecondSyncWithNothingNewAddsNoCalls() {
        int aid = connect(newAthlete());
        strava.devices.put(id(aid, RIDE_POWER), FakeStrava.NO_DEVICE);
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(aid, true);
        await().atMost(LIMIT).until(() -> !strava.lookups.isEmpty());
        strava.activities.put(token(aid), List.of());

        sync.runSyncNamesLater(aid, false);
        strava.gate.countDown();
        awaitIdle(aid);

        assertEquals(1, jobCount(aid));
        assertEquals(4, strava.lookups.size());
    }

    @Test
    void aRateLimitStopsTheLookupsAndTheNextSyncResumes() {
        int aid = connect(newAthlete());
        strava.devices.put(id(aid, RUN_LONG), FakeStrava.RATE_LIMITED);

        Map<String, Object> first = sync.runSyncNamesLater(aid, true);
        awaitIdle(aid);

        assertEquals(2, first.get("duplicates_removed"));
        assertEquals("succeeded", lastJob(aid).status);
        assertEquals(1, strava.lookups.size());
        assertNull(activity(aid, RIDE_EDGE).deviceName);

        strava.devices.put(id(aid, RUN_LONG), "Forerunner 965");
        strava.activities.put(token(aid), List.of());
        sync.runSyncNamesLater(aid, false);
        awaitIdle(aid);
        assertEquals("Edge 840", activity(aid, RIDE_EDGE).deviceName);
        assertEquals(1, activity(aid, RIDE_POWER).isDuplicate);
    }

    @Test
    void aDroppedConnectionSkipsThatNameOnly() {
        int aid = connect(newAthlete());
        strava.devices.put(id(aid, RIDE_POWER), FakeStrava.DROPPED);

        sync.runSyncNamesLater(aid, true);
        awaitIdle(aid);

        assertEquals("succeeded", lastJob(aid).status);
        assertNull(activity(aid, RIDE_POWER).deviceName);
        assertEquals("Edge 840", activity(aid, RIDE_EDGE).deviceName);
        assertEquals(1, activity(aid, RIDE_POWER).isDuplicate);
    }

    @Test
    void dataDeletedDuringTheLookupsStaysDeleted() {
        int aid = connect(newAthlete());
        strava.gate = new CountDownLatch(1);
        sync.runSyncNamesLater(aid, true);
        await().atMost(LIMIT).until(() -> !strava.lookups.isEmpty());
        QuarkusTransaction.requiringNew().run(() -> {
            Activity.delete("athleteId", aid);
            MetricDaily.delete("athleteId", aid);
        });

        strava.gate.countDown();
        awaitIdle(aid);

        assertEquals(0, (long) QuarkusTransaction.requiringNew().call(() ->
                Activity.count("athleteId", aid) + MetricDaily.count("athleteId", aid)));
    }

    /** The check-in and a request without async read the result as final. */
    @Test
    void aSyncThatWaitsHasTheNamesInItsResultAndStartsNoJob() {
        int aid = connect(newAthlete());

        Map<String, Object> result = sync.runSync(aid, true);

        assertEquals(0, result.get("device_remaining"));
        assertEquals("Edge 840", activity(aid, RIDE_EDGE).deviceName);
        assertEquals(1, activity(aid, RIDE_POWER).isDuplicate);
        assertEquals(0, jobCount(aid));
    }

    @Test
    void aSyncWithoutDoubleRecordingsStartsNoJob() {
        int aid = connect(newAthlete());
        strava.activities.put(token(aid), List.of(ride(id(aid, 1), 3, "08:00", 3600, true)));

        sync.runSyncNamesLater(aid, true);

        assertEquals(0, jobCount(aid));
        assertTrue(strava.lookups.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sync", "import", "dedup", "names"})
    void eachWriterWaitsForTheOneBeforeIt(String writer) throws InterruptedException {
        int aid = connect(newAthlete());
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> QuarkusTransaction.requiringNew().timeout(120).run(() -> {
            DedupService.lockWrites(aid);
            locked.countDown();
            awaitLatch(release);
        }));
        awaitLatch(locked);

        jobs.submit(aid, "probe", () -> switch (writer) {
            case "sync" -> sync.runSyncNamesLater(aid, true);
            case "import" -> sync.runImport(aid, strava.activities.get(token(aid)), null);
            case "dedup" -> dedup.rerun(aid, null, false, 0);
            default -> {
                dedup.persistDeviceNames(aid, Map.of(id(aid, 1), "Edge 840"));
                yield Map.of();
            }
        });
        try {
            await().atMost(LIMIT).until(() -> waitingForLock(aid) == 1);
            assertEquals("running", lastJob(aid).status);
        } finally {
            release.countDown();
            holder.join();
        }
        awaitIdle(aid);
        assertEquals("succeeded", lastJob(aid).status);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long waitingForLock(int aid) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) Activity.getEntityManager()
                .createNativeQuery("select count(*) from pg_locks where locktype = 'advisory' and not granted"
                        + " and objid = ?1").setParameter(1, aid).getSingleResult()).longValue());
    }

    private int newAthlete() {
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.persist();
            return a.id;
        });
    }

    /** Connects the athlete and gives Strava five recordings of three workouts. By data
     * alone the ride with power and the longer run win; by device name the others do. */
    private int connect(int aid) {
        athletes.add(aid);
        QuarkusTransaction.requiringNew().run(() -> {
            if (Athlete.findById(aid) == null) {
                Athlete.getEntityManager().createNativeQuery("INSERT INTO athlete (id) VALUES (" + aid + ")")
                        .executeUpdate();
            }
            Activity.delete("athleteId", aid);
            Athlete a = Athlete.findById(aid);
            a.ftp = a.thresholdPaceRun = a.cssSwim = a.weeklyHoursTarget = null;
            a.thresholdHr = a.maxHr = null;
            a.stravaAccessToken = token(aid);
            a.stravaRefreshToken = "refresh";
            a.stravaTokenExpiresAt = 9_999_999_999L;
        });
        strava.activities.put(token(aid), List.of(
                ride(id(aid, RIDE_POWER), 3, "08:00", 3600, true),
                ride(id(aid, RIDE_EDGE), 3, "08:01", 3500, false),
                activity(id(aid, RUN_LONG), "Run", 5, "07:00", 3000, 10_000),
                activity(id(aid, RUN_WATCH), "Run", 5, "07:01", 2900, 10_000),
                activity(id(aid, SWIM), "Swim", 6, "07:00", 1500, 1500)));
        strava.devices.put(id(aid, RIDE_POWER), "Zwift");
        strava.devices.put(id(aid, RIDE_EDGE), "Edge 840");
        strava.devices.put(id(aid, RUN_LONG), "Forerunner 965");
        strava.devices.put(id(aid, RUN_WATCH), "Apple Watch Ultra");
        return aid;
    }

    private static Map<String, Object> ride(long id, int daysAgo, String time, int seconds, boolean power) {
        Map<String, Object> m = activity(id, "Ride", daysAgo, time, seconds, 30_000);
        m.put("device_watts", power);
        if (power) m.put("weighted_average_watts", 210);
        return m;
    }

    /** Relative to today because the threshold inference reads the last 84 days. */
    private static Map<String, Object> activity(long id, String type, int daysAgo, String time,
            int seconds, int metres) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.put("sport_type", type);
        m.put("name", type);
        m.put("start_date_local", LocalDate.now().minusDays(daysAgo) + "T" + time + ":00Z");
        m.put("moving_time", seconds);
        m.put("elapsed_time", seconds);
        m.put("distance", metres);
        m.put("average_heartrate", 140);
        m.put("max_heartrate", 170);
        return m;
    }

    private static String token(int aid) {
        return "token-" + aid;
    }

    private static long id(int aid, int offset) {
        return 7_000_000_000L + aid * IDS_PER_ATHLETE + offset;
    }

    /** Everything the sync derives, with ids relative to the athlete. */
    private static List<String> state(int aid) {
        return QuarkusTransaction.requiringNew().call(() -> {
            long base = id(aid, 0);
            List<String> out = new ArrayList<>();
            for (Activity a : Activity.<Activity>list("athleteId = ?1 order by id", aid)) {
                out.add((a.id - base) + " " + a.deviceName + " dup=" + a.isDuplicate
                        + " kept=" + (a.primaryId == null ? null : a.primaryId - base)
                        + " " + a.tss + " " + a.intensityFactor + " " + a.tssMethod);
            }
            for (MetricDaily m : MetricDaily.<MetricDaily>list("athleteId = ?1 order by date", aid)) {
                out.add(m.date + " " + m.tss + " " + m.ctl + " " + m.atl + " " + m.tsb);
            }
            Athlete a = Athlete.findById(aid);
            out.add(a.ftp + " " + a.thresholdHr + " " + a.maxHr + " " + a.thresholdPaceRun
                    + " " + a.cssSwim + " " + a.weeklyHoursTarget);
            return out;
        });
    }

    /** xmin changes when a row is written again, even with the same values. */
    private static List<?> metricRowVersions(int aid) {
        return QuarkusTransaction.requiringNew().call(() -> MetricDaily.getEntityManager()
                .createNativeQuery("select cast(xmin as text) from metrics_daily where athlete_id = ?1 order by date")
                .setParameter(1, aid).getResultList());
    }

    private static int matchedWorkout(int aid, int offset) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Plan plan = new Plan();
            plan.athleteId = aid;
            plan.persist();
            PlannedWorkout w = new PlannedWorkout();
            w.athleteId = aid;
            w.planId = plan.id;
            w.date = "2026-06-01";
            w.sport = "Bike";
            w.status = "completed";
            w.matchedActivityId = id(aid, offset);
            w.persist();
            return w.id;
        });
    }

    private static Long match(int workout) {
        return QuarkusTransaction.requiringNew().call(() ->
                PlannedWorkout.<PlannedWorkout>findById(workout).matchedActivityId);
    }

    private static Activity activity(int aid, int offset) {
        return QuarkusTransaction.requiringNew().call(() -> Activity.findById(new Activity.PK(aid, id(aid, offset))));
    }

    private static Athlete athlete(int aid) {
        return QuarkusTransaction.requiringNew().call(() -> Athlete.findById(aid));
    }

    private static Job lastJob(int aid) {
        return QuarkusTransaction.requiringNew().call(() ->
                Job.find("athleteId = ?1 order by id desc", aid).firstResult());
    }

    private static long jobCount(int aid) {
        return QuarkusTransaction.requiringNew().call(() -> Job.count("athleteId", aid));
    }

    private static void awaitIdle(int aid) {
        await().atMost(LIMIT).until(() -> QuarkusTransaction.requiringNew().call(() ->
                Job.count("athleteId = ?1 and status in ('queued', 'running')", aid)) == 0);
    }

    private static void awaitStatus(int job, String status) {
        await().atMost(LIMIT).until(() -> status.equals(
                QuarkusTransaction.requiringNew().call(() -> Job.<Job>findById(job).status)));
    }
}
