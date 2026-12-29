package io.gamov.irontrainer.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.DbWork;
import io.gamov.irontrainer.tests.FitnessTests;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Saving a plan's workouts: the rows stored, their order, and the database work. */
@QuarkusTest
class PlanWorkoutWriteTest {

    static final int AID = 7302;
    static final LocalDate MONDAY = LocalDate.parse("2026-01-05");
    /** The PostgreSQL driver splits a batch of 300 rows into 5 multi-row INSERTs. */
    static final int MAX_INSERT_COMMANDS = 10;

    @Inject
    PlanTargets targets;

    @AfterEach
    void clean() {
        PlanFixtures.remove(AID);
    }

    @Test
    void savingMoreWorkoutsTakesNoMoreStatements() {
        int planId = PlanFixtures.athleteWithPlan(AID, "[]");

        DbWork small = DbWork.of(() -> save(planId, workouts(3)));
        DbWork large = DbWork.of(() -> save(planId, workouts(300)));

        assertEquals(300, stored(planId).size());
        assertEquals(small, large);
        assertTrue(insertCommands(planId) <= MAX_INSERT_COMMANDS, "INSERT commands: " + insertCommands(planId));
    }

    @Test
    void refreshingMoreWeeksTakesNoMoreStatements() {
        PlanFixtures.athleteWithPlan(AID, weeks(3));
        DbWork small = DbWork.of(() -> assertEquals(3, targets.refreshFuture(AID, MONDAY)));
        int planId = PlanFixtures.athleteWithPlan(AID, weeks(40));
        DbWork large = DbWork.of(() -> assertEquals(40, targets.refreshFuture(AID, MONDAY)));

        assertEquals(240, stored(planId).size());
        assertEquals(small, large);
        assertTrue(insertCommands(planId) <= MAX_INSERT_COMMANDS, "INSERT commands: " + insertCommands(planId));
    }

    @Test
    void idsFollowTheGivenOrder() {
        int planId = PlanFixtures.athleteWithPlan(AID, "[]");
        List<Map<String, Object>> workouts = workouts(300);

        save(planId, workouts);

        assertEquals(workouts.stream().map(w -> w.get("title")).toList(),
                stored(planId).stream().map(w -> w.title).toList());
    }

    @Test
    void replacingAWeekKeepsTheOtherWeeks() {
        int planId = PlanFixtures.athleteWithPlan(AID, "[]");
        save(planId, List.of(workout("2026-01-11", "before"), workout("2026-01-12", "first day"),
                workout("2026-01-18", "last day"), workout("2026-01-19", "after")));

        QuarkusTransaction.requiringNew().run(() -> PlannedWorkout.replaceWeek(
                AID, planId, "2026-01-12", "2026-01-18", List.of(workout("2026-01-14", "new"))));

        assertEquals(List.of("before", "after", "new"), stored(planId).stream().map(w -> w.title).toList());
    }

    @Test
    void replacingAWeekKeepsAScheduledFitnessTest() {
        int planId = PlanFixtures.athleteWithPlan(AID, weeks(1));
        save(planId, List.of(workout("2026-01-14", "old")));
        scheduleFtpTest(planId, "2026-01-14");

        QuarkusTransaction.requiringNew().run(() -> replaceWeek(planId, "new"));
        assertEquals(List.of("Bike: 20-min FTP (test)", "new"), titles(planId));

        // Applying a test result rebuilds the coming weeks.
        assertEquals(1, targets.refreshFuture(AID, MONDAY));
        assertEquals(1, titles(planId).stream().filter("Bike: 20-min FTP (test)"::equals).count());
        assertFalse(titles(planId).contains("new"));
    }

    @Test
    void aPlannerWorkoutMarkedAsATestIsStillReplaced() {
        int planId = PlanFixtures.athleteWithPlan(AID, "[]");
        Map<String, Object> marked = workout("2026-01-14", "from the model");
        marked.put("intensity", "test");
        save(planId, List.of(marked));

        QuarkusTransaction.requiringNew().run(() -> replaceWeek(planId, "new"));

        assertEquals(List.of("new"), titles(planId));
    }

    /** Two check-ins at once re-plan the same week: the second waits, then replaces the first one's rows. */
    @Test
    void replacingAWeekTwiceAtOnceStoresItOnce() throws Exception {
        int planId = PlanFixtures.athleteWithPlan(AID, "[]");
        save(planId, List.of(workout("2026-01-14", "old")));
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> second = QuarkusTransaction.requiringNew().call(() -> {
                replaceWeek(planId, "first");
                Future<?> other = threads.submit(
                        () -> QuarkusTransaction.requiringNew().run(() -> replaceWeek(planId, "second")));
                awaitBlockedWriter(other);
                return other;
            });
            second.get(10, TimeUnit.SECONDS);
        }

        assertEquals(List.of("second"), stored(planId).stream().map(w -> w.title).toList());
    }

    private static void scheduleFtpTest(int planId, String date) {
        Map<String, Object> test = FitnessTests.toWorkout("bike-ftp-20");
        PlannedWorkout w = new PlannedWorkout();
        w.athleteId = AID;
        w.planId = planId;
        w.date = date;
        w.sport = (String) test.get("sport");
        w.title = (String) test.get("title");
        w.intensity = (String) test.get("intensity");
        QuarkusTransaction.requiringNew().run(() -> w.persist());
    }

    private static List<String> titles(int planId) {
        return stored(planId).stream().map(w -> w.title).toList();
    }

    private static void replaceWeek(int planId, String title) {
        PlannedWorkout.replaceWeek(AID, planId, "2026-01-12", "2026-01-18", List.of(workout("2026-01-14", title)));
    }

    /** Returns once another connection waits for a lock this transaction holds. */
    private static void awaitBlockedWriter(Future<?> writer) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Object blocked = PlannedWorkout.getEntityManager().createNativeQuery("select exists (select 1"
                    + " from pg_locks l where not l.granted and pg_backend_pid() = any(pg_blocking_pids(l.pid)))")
                    .getSingleResult();
            if ((Boolean) blocked) {
                return;
            }
            assertFalse(writer.isDone(), "the second writer did not wait");
            Thread.sleep(10);
        }
        throw new AssertionError("the second writer never waited for the first");
    }

    @Test
    void failedSaveKeepsTheOldWorkouts() {
        int planId = PlanFixtures.athleteWithPlan(AID, "[]");
        save(planId, workouts(20));
        List<Integer> before = stored(planId).stream().map(w -> w.id).toList();
        List<Map<String, Object>> bad = workouts(200);
        bad.get(150).put("sport", null);   // NOT NULL column

        assertThrows(RuntimeException.class, () -> save(planId, bad));
        assertThrows(RuntimeException.class, () -> QuarkusTransaction.requiringNew().run(
                () -> PlannedWorkout.replaceWeek(AID, planId, "2026-01-01", "2026-12-31", bad)));

        assertEquals(before, stored(planId).stream().map(w -> w.id).toList());
    }

    /** A later week wins the days it shares with an earlier one, as with one delete per week. */
    @Test
    void refreshOfOverlappingWeeksStoresEachDayOnce() {
        int planId = PlanFixtures.athleteWithPlan(AID, "[" + week("2026-01-12") + "," + week("2026-01-12")
                + "," + week("2026-01-16") + "]");

        assertEquals(3, targets.refreshFuture(AID, MONDAY));

        // Sessions fall on days 1, 1, 2, 3, 5 and 6 of a week.
        assertEquals(List.of("2026-01-13", "2026-01-13", "2026-01-14", "2026-01-15",
                "2026-01-17", "2026-01-17", "2026-01-18", "2026-01-19", "2026-01-21", "2026-01-22"),
                stored(planId).stream().map(w -> w.date).toList());
    }

    private static void save(int planId, List<Map<String, Object>> workouts) {
        QuarkusTransaction.requiringNew().run(() -> PlannedWorkout.saveAll(AID, planId, workouts));
    }

    /** In insertion order. */
    private static List<PlannedWorkout> stored(int planId) {
        return QuarkusTransaction.requiringNew().call(
                () -> PlannedWorkout.<PlannedWorkout>list("planId = ?1 order by id", planId));
    }

    /** cmin numbers the commands of a transaction; Hibernate does not count JDBC batches. */
    private static long insertCommands(int planId) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) PlannedWorkout.getEntityManager()
                .createNativeQuery("SELECT count(DISTINCT cmin::text) FROM planned_workouts WHERE plan_id = ?1")
                .setParameter(1, planId).getSingleResult()).longValue());
    }

    private static List<Map<String, Object>> workouts(int count) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(workout(MONDAY.plusDays(i / 2).toString(), "w" + i));
        }
        return out;
    }

    private static Map<String, Object> workout(String date, String title) {
        Map<String, Object> w = new HashMap<>();
        w.put("date", date);
        w.put("sport", "Run");
        w.put("title", title);
        w.put("duration_s", 3600);
        w.put("steps", List.of(Map.of("type", "steady")));
        return w;
    }

    private static String weeks(int count) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            out.add(week(MONDAY.plusWeeks(i).toString()));
        }
        return "[" + String.join(",", out) + "]";
    }

    private static String week(String start) {
        return "{\"week_start\":\"" + start + "\",\"phase\":\"base\",\"target_hours\":8.0}";
    }
}
