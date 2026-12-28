package io.gamov.irontrainer.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.util.Iso;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The day index gives exactly the matches, statuses and counts of the full scan. */
class ReconcileMatchTest {

    private static final long SEED = 20261226L;
    private static final int CASES = 2_000;
    private static final int DAYS = 12;
    private static final LocalDate FIRST = LocalDate.of(2026, 6, 10);
    private static final LocalDate TODAY = FIRST.plusDays(DAYS - 3);
    private static final String[] PLANNED_SPORTS = {"Bike", "Run", "Swim", "Brick", "Brick", "Strength"};
    private static final String[] SPORTS = {"Bike", "Bike", "Run", "Run", "Swim", "Other", "Brick", null};
    private static final String[] STATUSES = {"planned", "planned", "completed", "skipped", null};
    // Few values, so that equal loads are common.
    private static final Double[] LOADS = {null, 0.0, 40.0, 40.0, 55.5, 80.0};
    private static final String[] BAD_DATES = {null, "", "not a date", "2026-06-31T08:00:00Z", "2026-06-1"};

    private static PlannedWorkout workout(String date, String sport, String status) {
        PlannedWorkout w = new PlannedWorkout();
        w.date = date; w.sport = sport; w.status = status;
        w.matchedActivityId = "completed".equals(status) ? 777L : null;
        return w;
    }

    private static Activity act(long id, String sport, String start, Double tss) {
        Activity a = new Activity();
        a.id = id; a.sport = sport; a.startDate = start; a.tss = tss;
        return a;
    }

    private static List<PlannedWorkout> copy(List<PlannedWorkout> workouts) {
        return workouts.stream().map(w -> {
            PlannedWorkout c = workout(w.date, w.sport, w.status);
            c.matchedActivityId = w.matchedActivityId;
            return c;
        }).toList();
    }

    private static List<String> outcome(List<PlannedWorkout> workouts) {
        return workouts.stream().map(w -> w.status + " " + w.matchedActivityId).toList();
    }

    /** Runs both on the order the queries use and returns each workout as "status activity". */
    private static List<String> assertSameAsFullScan(List<PlannedWorkout> workouts, List<Activity> acts,
                                                     String label) {
        List<Activity> ordered = new ArrayList<>(acts);
        ordered.sort(Comparator.comparing(a -> a.startDate, Comparator.nullsLast(Comparator.naturalOrder())));
        List<PlannedWorkout> expected = copy(workouts);
        List<PlannedWorkout> actual = copy(workouts);
        Map<String, Object> expectedCounts = ReconcileReference.match(expected, ordered, TODAY);
        assertEquals(expectedCounts, Reconcile.match(actual, ordered, TODAY, Iso::parseDate), label);
        assertEquals(outcome(expected), outcome(actual), label);
        return outcome(actual);
    }

    private static List<PlannedWorkout> on(String date, String... sports) {
        return Arrays.stream(sports).map(s -> workout(date, s, "planned")).toList();
    }

    @Test
    void prefersTheSameDayOverABiggerLoadOnTheNextOrPreviousDay() {
        assertEquals(List.of("completed 2"), assertSameAsFullScan(on("2026-06-12", "Run"), List.of(
                act(1, "Run", "2026-06-11T08:00:00Z", 200.0),
                act(2, "Run", "2026-06-12T08:00:00Z", 10.0),
                act(3, "Run", "2026-06-13T08:00:00Z", 200.0)), "same day"));
    }

    @Test
    void takesTheBiggestLoadAndThenTheEarliestStart() {
        assertEquals(List.of("completed 3", "completed 1", "completed 2", "completed 4", "skipped null"),
                assertSameAsFullScan(on("2026-06-12", "Run", "Run", "Run", "Run", "Run"), List.of(
                        act(1, "Run", "2026-06-12T06:00:00Z", 40.0),
                        act(2, "Run", "2026-06-12T07:00:00Z", 40.0),
                        act(3, "Run", "2026-06-12T20:00:00Z", 60.0),
                        act(4, "Run", "2026-06-12T05:00:00Z", null)), "load, then start"));
    }

    @Test
    void anEqualLoadOnBothNeighbourDaysGoesToTheDayBefore() {
        assertEquals(List.of("completed 1", "completed 2"),
                assertSameAsFullScan(on("2026-06-12", "Run", "Run"), List.of(
                        act(2, "Run", "2026-06-13T06:00:00Z", 40.0),
                        act(1, "Run", "2026-06-11T20:00:00Z", 40.0)), "day before"));
    }

    @Test
    void aBrickTakesTheRideWhenTheRunHasTheSameDayAndLoad() {
        assertEquals(List.of("completed 2", "completed 1", "skipped null"),
                assertSameAsFullScan(on("2026-06-12", "Brick", "Brick", "Brick"), List.of(
                        act(1, "Run", "2026-06-12T06:00:00Z", 40.0),
                        act(2, "Bike", "2026-06-12T09:00:00Z", 40.0),
                        act(3, "Swim", "2026-06-12T05:00:00Z", 90.0),
                        act(4, "Brick", "2026-06-12T05:00:00Z", 90.0)), "brick"));
    }

    @Test
    void twoDaysAwayIsTooFarAcrossAMonthEnd() {
        assertEquals(List.of("skipped null", "completed 2"), assertSameAsFullScan(List.of(
                workout("2026-05-31", "Run", "planned"), workout("2026-05-31", "Bike", "planned")), List.of(
                act(1, "Run", "2026-06-02T00:00:00Z", 40.0),
                act(2, "Bike", "2026-06-01T23:59:59Z", 40.0)), "two days"));
    }

    @Test
    void usesTheWrittenDateAndLeavesOutUnusableRows() {
        assertEquals(List.of("completed 1", "completed 2", "completed 3", "skipped null"),
                assertSameAsFullScan(on("2026-06-12", "Run", "Bike", "Swim", "Swim"), List.of(
                        act(1, "Run", "2026-06-13T23:30:00-05:00", 40.0),
                        act(2, "Bike", "2026-06-11 00:10:00", 40.0),
                        act(3, "Swim", "2026-06-12", 40.0),
                        act(4, "Swim", "2026-06-31T08:00:00Z", 40.0),
                        act(5, "Swim", null, 40.0),
                        act(6, null, "2026-06-12T08:00:00Z", 40.0)), "formats"));
    }

    @Test
    void futureUntrackedAndUndatedWorkoutsKeepTheirRules() {
        assertEquals(List.of("planned null", "completed 777", "completed 777"), assertSameAsFullScan(List.of(
                workout(TODAY.plusDays(1).toString(), "Run", "completed"),
                workout("2026-06-12", "Strength", "completed"),
                workout("not a date", "Run", "completed")), List.of(
                act(1, "Run", TODAY + "T08:00:00Z", 40.0)), "other rows"));
    }

    @Test
    void agreesWithTheFullScanOnGeneratedPlans() {
        Random rnd = new Random(SEED);
        int completed = 0, skipped = 0;
        for (int i = 0; i < CASES; i++) {
            List<PlannedWorkout> workouts = new ArrayList<>();
            for (int n = rnd.nextInt(25); n > 0; n--) {
                String date = rnd.nextInt(30) == 0 ? "not a date" : day(rnd).toString();
                workouts.add(workout(date, PLANNED_SPORTS[rnd.nextInt(PLANNED_SPORTS.length)],
                        STATUSES[rnd.nextInt(STATUSES.length)]));
            }
            workouts.sort(Comparator.comparing(w -> w.date));
            List<Activity> acts = new ArrayList<>();
            for (int n = rnd.nextInt(40); n > 0; n--) {
                acts.add(act(n, SPORTS[rnd.nextInt(SPORTS.length)], start(rnd), LOADS[rnd.nextInt(LOADS.length)]));
            }
            for (String row : assertSameAsFullScan(workouts, acts, "case " + i + " of seed " + SEED)) {
                if (row.startsWith("completed") && !row.endsWith("777")) completed++;
                if (row.startsWith("skipped")) skipped++;
            }
        }
        assertTrue(completed > CASES && skipped > CASES, "both outcomes occur: " + completed + ", " + skipped);
    }

    private static LocalDate day(Random rnd) {
        return FIRST.plusDays(rnd.nextInt(DAYS));
    }

    private static String start(Random rnd) {
        // Whole hours, so that equal starts occur.
        String iso = day(rnd) + "T%02d:00:00".formatted(rnd.nextInt(24));
        return switch (rnd.nextInt(10)) {
            case 0 -> iso;
            case 1 -> iso.replace('T', ' ');
            case 2 -> iso + "+02:00";
            case 3 -> iso + "-05:00";
            case 4 -> iso.substring(0, 10);
            case 5 -> BAD_DATES[rnd.nextInt(BAD_DATES.length)];
            default -> iso + "Z";
        };
    }

    @Test
    void readsEachDateOnceHoweverManyWorkoutsThereAre() {
        List<PlannedWorkout> workouts = new ArrayList<>();
        List<Activity> acts = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            workouts.add(workout(TODAY.minusDays(i).toString(), "Run", "planned"));
            acts.add(act(i + 1, "Run", TODAY.minusDays(i) + "T08:00:00Z", 40.0));
        }
        AtomicInteger parsed = new AtomicInteger();

        Map<String, Object> counts = Reconcile.match(workouts, acts, TODAY, s -> {
            parsed.incrementAndGet();
            return Iso.parseDate(s);
        });

        assertEquals(100, counts.get("completed"));
        assertEquals(200, parsed.get());
    }
}
