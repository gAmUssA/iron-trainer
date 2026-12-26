package io.gamov.irontrainer.strava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.util.Iso;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Clustering gives exactly the all-pairs result (same clusters, order, members
 * and primary) without comparing all pairs. */
class DedupClusteringTest {

    private static final long SEED = 20260620L;
    private static final int CASES = 400;
    private static final int MAX_ACTIVITIES = 60;
    private static final LocalDateTime BASE = LocalDateTime.of(2026, 6, 20, 0, 0);
    private static final String[] SPORTS = {"Bike", "Bike", "Run", "Swim", "Other", null};
    private static final Integer[] DURATIONS = {null, 0, 900, 1799, 1800, 3600, 3601, 7200};
    private static final String[] DEVICES = {null, "", "Apple Watch Series 9", "Garmin Edge 1040"};
    private static final String[] BAD_DATES = {null, "", "not a date", "2026-13-40T00:00:00"};

    private static Activity act(long id, String sport, String start, Integer moving) {
        Activity a = new Activity();
        a.id = id; a.sport = sport; a.startDate = start; a.movingTime = moving;
        return a;
    }

    private static List<List<Long>> ids(List<List<Activity>> clusters) {
        return clusters.stream().map(c -> c.stream().map(a -> a.id).toList()).toList();
    }

    /** Checks against the reference and returns the clusters as ordered ids. */
    private static List<List<Long>> assertSameAsReference(List<Activity> acts, String label) {
        List<List<Activity>> expected = DedupReference.clusterDuplicates(acts);
        List<List<Activity>> actual = Dedup.clusterDuplicates(acts);
        assertEquals(ids(expected), ids(actual), label);
        assertEquals(expected.stream().map(c -> Dedup.primaryOf(c).id).toList(),
                actual.stream().map(c -> Dedup.primaryOf(c).id).toList(), label);
        return ids(actual);
    }

    @Test
    void chainsThroughAnyMember() {
        List<Activity> acts = List.of(
                act(1, "Run", "2026-06-20T08:00:00Z", 3600),
                act(2, "Run", "2026-06-20T08:20:00Z", 3600),
                act(3, "Run", "2026-06-20T08:40:00Z", 3600),
                act(4, "Run", "2026-06-20T09:00:01Z", 3600));
        assertEquals(List.of(List.of(1L, 2L, 3L)), assertSameAsReference(acts, "chain"));
    }

    @Test
    void joinsTheOldestMatchingClusterEvenWhenALaterOneStartsNearer() {
        // 3 matches both clusters: 1 (15 min away) and 2 (1 min away).
        List<Activity> acts = List.of(
                act(1, "Bike", "2026-06-20T08:06:00Z", 1800),
                act(2, "Bike", "2026-06-20T08:20:00Z", 7200),
                act(3, "Bike", "2026-06-20T08:21:00Z", 3600));
        assertEquals(List.of(List.of(1L, 3L)), assertSameAsReference(acts, "oldest wins"));
    }

    @Test
    void joinsTheOldestClusterWhenItSitsInALaterTimeWindow() {
        // Text order puts the 08:30 cluster first ('T' sorts after ' ').
        List<Activity> acts = List.of(
                act(1, "Bike", "2026-06-20 08:30:00", 1800),
                act(2, "Bike", "2026-06-20T08:14:00", 7200),
                act(3, "Bike", "2026-06-20T08:25:00", 3600));
        assertEquals(List.of(List.of(1L, 3L)), assertSameAsReference(acts, "text order"));
    }

    @Test
    void toleranceIsInclusiveOnBothSidesOfAWindowEdge() {
        assertEquals(1, assertSameAsReference(List.of(
                act(1, "Run", "2026-06-20T07:59:59Z", 3600),
                act(2, "Run", "2026-06-20T08:19:59Z", 3600)), "20 min").size());
        assertEquals(0, assertSameAsReference(List.of(
                act(1, "Run", "2026-06-20T08:00:00Z", 3600),
                act(2, "Run", "2026-06-20T08:20:00.000001Z", 3600)), "just over").size());
        assertEquals(1, assertSameAsReference(List.of(
                act(1, "Run", "1969-12-31T23:50:00Z", 3600),
                act(2, "Run", "1970-01-01T00:10:00Z", 3600)), "before 1970").size());
    }

    @Test
    void offsetsAreStrippedAndUnusableRowsNeverCluster() {
        List<Activity> acts = List.of(
                act(1, "Run", "2026-06-20T08:00:00+02:00", 3600),
                act(2, "Run", "2026-06-20T08:01:00-05:00", 3600),
                act(3, "Run", null, 3600), act(4, "Run", null, 3600),
                act(5, "Run", "not a date", 3600), act(6, "Run", "not a date", 3600),
                act(7, "Other", "2026-06-20T08:00:00Z", 3600),
                act(8, "Other", "2026-06-20T08:00:00Z", 3600),
                act(9, null, "2026-06-20T08:00:00Z", 3600),
                act(10, null, "2026-06-20T08:00:00Z", 3600));
        assertEquals(List.of(List.of(1L, 2L), List.of(9L, 10L)),
                assertSameAsReference(acts, "unusable rows"));
    }

    @Test
    void equalStartsKeepInputOrder() {
        List<Activity> acts = List.of(
                act(9, "Run", "2026-06-20T08:00:00Z", 3600),
                act(3, "Run", "2026-06-20T08:00:00Z", 1700),
                act(5, "Run", "2026-06-20T08:00:00Z", 3600),
                act(1, "Run", "2026-06-20T08:00:00Z", 1800));
        assertEquals(List.of(List.of(9L, 5L, 1L)), assertSameAsReference(acts, "ties"));
    }

    @Test
    void aFarOffYearDoesNotFailTheScan() {
        // Gaps over 292 years overflow a nanosecond count.
        List<Activity> acts = List.of(
                act(1, "Run", "0001-01-01T00:00:00Z", 3600),
                act(2, "Run", "2026-06-20T08:00:00Z", 3600),
                act(3, "Run", "2026-06-20T08:01:00Z", 3600));
        assertEquals(List.of(List.of(2L, 3L)), ids(Dedup.clusterDuplicates(acts)));
    }

    @Test
    void matchesTheReferenceOnGeneratedActivities() {
        Random rnd = new Random(SEED);
        int clusters = 0;
        int outOfTimeOrder = 0;
        for (int i = 0; i < CASES; i++) {
            // From 40 minutes (everything overlaps) to 20 hours (mostly apart).
            int spanSeconds = 60 * (40 + rnd.nextInt(30) * 40);
            List<Activity> acts = new ArrayList<>();
            int size = rnd.nextInt(MAX_ACTIVITIES + 1);
            for (int n = 0; n < size; n++) acts.add(generated(rnd, n + 1, spanSeconds));
            List<List<Long>> found = assertSameAsReference(acts, "case " + i + " of seed " + SEED);
            clusters += found.size();
            if (textOrderIsNotTimeOrder(acts)) outOfTimeOrder++;
        }
        assertTrue(clusters > CASES, "generated inputs must contain duplicates: " + clusters);
        assertTrue(outOfTimeOrder > CASES / 2, "and mixed date formats: " + outOfTimeOrder);
    }

    private static Activity generated(Random rnd, long id, int spanSeconds) {
        // Half of the starts are whole 10-minute steps, to hit ties and exact limits.
        int second = rnd.nextBoolean() ? rnd.nextInt(spanSeconds) : 600 * rnd.nextInt(spanSeconds / 600);
        Activity a = act(id, SPORTS[rnd.nextInt(SPORTS.length)],
                date(rnd, BASE.plusSeconds(second)), DURATIONS[rnd.nextInt(DURATIONS.length)]);
        a.deviceName = DEVICES[rnd.nextInt(DEVICES.length)];
        a.avgHr = rnd.nextBoolean() ? 150.0 : null;
        a.weightedPower = rnd.nextBoolean() ? 210.0 : null;
        return a;
    }

    private static String date(Random rnd, LocalDateTime t) {
        String iso = t.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        return switch (rnd.nextInt(10)) {
            case 0 -> iso;
            case 1 -> iso.replace('T', ' ');
            case 2 -> iso + "+02:00";
            case 3 -> iso + "-05:00";
            case 4 -> iso + ".500Z";
            case 5 -> t.toLocalDate().toString();
            case 6 -> BAD_DATES[rnd.nextInt(BAD_DATES.length)];
            default -> iso + "Z";
        };
    }

    private static boolean textOrderIsNotTimeOrder(List<Activity> acts) {
        List<LocalDateTime> starts = acts.stream()
                .filter(a -> Iso.parseDateTime(a.startDate) != null)
                .sorted(Comparator.comparing(a -> a.startDate))
                .map(a -> Iso.parseDateTime(a.startDate))
                .toList();
        return !starts.equals(starts.stream().sorted().toList());
    }

    /** Pair comparisons for {@code count} runs, one every {@code stepSeconds}. */
    private static long comparisons(int count, int stepSeconds, Integer moving) {
        List<Activity> acts = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            acts.add(act(i + 1, "Run", BASE.plusSeconds((long) i * stepSeconds) + ":00Z", moving));
        }
        AtomicLong calls = new AtomicLong();
        Dedup.clusterDuplicates(acts, (a, b) -> {
            calls.incrementAndGet();
            return Dedup.sameEvent(a, b);
        });
        return calls.get();
    }

    @Test
    void comparesOnlyActivitiesThatStartNearEachOther() {
        assertEquals(0, comparisons(3000, 86_400, 3600), "one a day: nothing is near");
        long spaced = comparisons(3000, 600, 3600);
        assertTrue(spaced > 0 && spaced <= 3000 * 6L, "one every 10 min: " + spaced);
        long same = comparisons(3000, 0, 3600);
        assertEquals(2999, same, "all at once: the first member already matches");
    }
}
