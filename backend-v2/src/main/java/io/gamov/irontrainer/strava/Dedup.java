package io.gamov.irontrainer.strava;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.util.Iso;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.BiPredicate;

/** Detect duplicate activities — the same workout captured by more than one
 * device. Faithful port of app/dedup.py. Pure logic over Activity rows: cluster
 * same-event same-sport activities, then pick which one to keep (cycling →
 * bike computer, else Apple Watch, then richer data, then longest). */
public final class Dedup {

    private Dedup() {}

    static final long START_TOLERANCE_S = 20 * 60;
    static final double DURATION_RATIO_MIN = 0.5;
    private static final String[] BIKE_COMPUTERS =
            {"edge", "elemnt", "wahoo", "bolt", "roam", "karoo", "hammerhead"};

    /** An activity with its start parsed once: naive wall-clock, tz stripped. */
    record Timed(Activity activity, LocalDateTime start) {}

    /** Same-sport activities whose start falls in one tolerance-wide window. */
    private record Slot(String sport, long window) {}

    static boolean isAppleWatch(String deviceName) {
        return deviceName != null && !deviceName.isEmpty()
                && deviceName.toLowerCase().contains("apple watch");
    }

    static boolean isBikeComputer(String deviceName) {
        if (deviceName == null || deviceName.isEmpty()) return false;
        String lower = deviceName.toLowerCase();
        for (String k : BIKE_COMPUTERS) {
            if (lower.contains(k)) return true;
        }
        return false;
    }

    /** Whether two activities of one sport are the same event. */
    static boolean sameEvent(Timed a, Timed b) {
        // Fractional seconds, matching Python's timedelta.total_seconds().
        double gap = Math.abs(Duration.between(a.start(), b.start()).toNanos()) / 1e9;
        if (gap > START_TOLERANCE_S) return false;
        long da = a.activity().movingTime == null ? 0 : a.activity().movingTime;
        long db = b.activity().movingTime == null ? 0 : b.activity().movingTime;
        if (da <= 0 || db <= 0) return gap <= 120;  // tight start match fallback
        double ratio = (double) Math.min(da, db) / Math.max(da, db);
        return ratio >= DURATION_RATIO_MIN;
    }

    /** Groups (size ≥ 2) of activities that represent the same event. An activity
     * joins the oldest cluster that holds any matching member. */
    public static List<List<Activity>> clusterDuplicates(List<Activity> activities) {
        return clusterDuplicates(activities, Dedup::sameEvent);
    }

    /** Takes the pair rule as a parameter so a test can count the comparisons. */
    static List<List<Activity>> clusterDuplicates(List<Activity> activities,
            BiPredicate<Timed, Timed> sameEvent) {
        List<Activity> ordered = new ArrayList<>(activities);
        ordered.sort(Comparator.comparing(a -> a.startDate == null ? "" : a.startDate));
        List<List<Activity>> clusters = new ArrayList<>();
        // Per slot: cluster index → members. Looking up by time, not by position,
        // keeps this correct when the text order above is not the time order.
        Map<Slot, NavigableMap<Integer, List<Timed>>> slots = new HashMap<>();
        for (Activity act : ordered) {
            LocalDateTime start = Iso.parseDateTime(act.startDate);
            if (start == null || "Other".equals(act.sport)) continue;  // never matches
            Timed timed = new Timed(act, start);
            long window = Math.floorDiv(start.toEpochSecond(ZoneOffset.UTC), START_TOLERANCE_S);
            int target = clusters.size();
            // Starts within the tolerance are at most one window apart.
            for (long w = window - 1; w <= window + 1; w++) {
                NavigableMap<Integer, List<Timed>> slot = slots.get(new Slot(act.sport, w));
                if (slot != null) target = firstMatch(slot, target, timed, sameEvent);
            }
            if (target == clusters.size()) clusters.add(new ArrayList<>());
            clusters.get(target).add(act);
            slots.computeIfAbsent(new Slot(act.sport, window), k -> new TreeMap<>())
                    .computeIfAbsent(target, k -> new ArrayList<>())
                    .add(timed);
        }
        List<List<Activity>> dups = new ArrayList<>();
        for (List<Activity> c : clusters) if (c.size() > 1) dups.add(c);
        return dups;
    }

    /** The lowest cluster index below {@code limit} with a match in this slot, else {@code limit}. */
    private static int firstMatch(NavigableMap<Integer, List<Timed>> slot, int limit,
            Timed timed, BiPredicate<Timed, Timed> sameEvent) {
        for (Map.Entry<Integer, List<Timed>> e : slot.headMap(limit, false).entrySet()) {
            for (Timed member : e.getValue()) {
                if (sameEvent.test(timed, member)) return e.getKey();
            }
        }
        return limit;
    }

    private static int hasPower(Activity a) {
        boolean pm = a.hasPowerMeter != null && a.hasPowerMeter != 0;
        boolean wp = a.weightedPower != null && a.weightedPower != 0.0;
        return (pm || wp) ? 1 : 0;
    }

    private static int hasHr(Activity a) {
        return (a.avgHr != null && a.avgHr != 0.0) ? 1 : 0;
    }

    // Source-preference score (higher = better), sport-aware. Ties keep the
    // first max, matching Python's max() over the start_date-ordered cluster.
    private static Comparator<Activity> scoreComparator(String sport) {
        Comparator<Activity> length = Comparator
                .comparingInt((Activity a) -> a.movingTime == null ? 0 : a.movingTime)
                .thenComparingDouble(a -> a.distance == null ? 0.0 : a.distance);
        if ("Bike".equals(sport)) {
            return Comparator.comparingInt((Activity a) -> isBikeComputer(a.deviceName) ? 1 : 0)
                    .thenComparingInt(Dedup::hasPower)
                    .thenComparingInt(Dedup::hasHr)
                    .thenComparing(length);
        }
        return Comparator.comparingInt((Activity a) -> isAppleWatch(a.deviceName) ? 1 : 0)
                .thenComparingInt(Dedup::hasHr)
                .thenComparingInt(Dedup::hasPower)
                .thenComparing(length);
    }

    /** Result of a dedup pass: the same-event clusters and the duplicate count. */
    public record Result(List<List<Activity>> clusters, int duplicates) {}

    /** Ids of clustered (in a duplicate cluster) activities that lack a device
     * name — the set worth a Strava detail fetch, since device name drives
     * primary selection (Apple Watch / bike computer first). Order preserved.
     * Mirrors services.deduplicate's `need` list. */
    public static List<Long> clusteredNeedingDevice(List<Activity> acts) {
        List<Long> need = new ArrayList<>();
        for (List<Activity> cluster : clusterDuplicates(acts)) {
            for (Activity a : cluster) {
                if (a.deviceName == null || a.deviceName.isEmpty()) need.add(a.id);
            }
        }
        return need;
    }

    /** Apply fetched device names onto the (managed) activities — id → name, where
     * name may be null when Strava reported none (a fetched-but-deviceless
     * activity stays "remaining", matching services.deduplicate). */
    public static void applyDeviceNames(List<Activity> acts, java.util.Map<Long, String> devices) {
        if (devices.isEmpty()) return;
        for (Activity a : acts) {
            if (devices.containsKey(a.id)) a.deviceName = devices.get(a.id);
        }
    }

    /** device_remaining: clustered activities still without a device name (Python
     * counts any falsy device_name — null OR empty). Single source for the rule. */
    public static int countDeviceless(List<List<Activity>> clusters) {
        int n = 0;
        for (List<Activity> c : clusters) {
            for (Activity a : c) {
                if (a.deviceName == null || a.deviceName.isEmpty()) n++;
            }
        }
        return n;
    }

    /** clear_duplicate_flags → cluster → mark: reset every activity, cluster the
     * same-event ones, and flag all-but-the-primary in each cluster. Mutates the
     * passed (managed) entities. Shared by POST /dedup and the sync. */
    public static Result markDuplicates(List<Activity> acts) {
        for (Activity a : acts) {
            a.isDuplicate = 0;
            a.primaryId = null;
        }
        List<List<Activity>> clusters = clusterDuplicates(acts);
        int duplicates = 0;
        for (List<Activity> cluster : clusters) {
            Activity primary = primaryOf(cluster);
            for (Activity a : cluster) {
                boolean isDup = !a.id.equals(primary.id);
                a.isDuplicate = isDup ? 1 : 0;
                a.primaryId = primary.id;
                if (isDup) duplicates++;
            }
        }
        return new Result(clusters, duplicates);
    }

    /** The activity to keep from a duplicate cluster (sport-aware). */
    public static Activity primaryOf(List<Activity> cluster) {
        if (cluster.isEmpty()) return null;
        String sport = cluster.get(0).sport;
        Comparator<Activity> cmp = scoreComparator(sport);
        Activity best = cluster.get(0);
        for (int i = 1; i < cluster.size(); i++) {
            // Strictly-greater keeps the FIRST max on ties (Python max semantics).
            if (cmp.compare(cluster.get(i), best) > 0) best = cluster.get(i);
        }
        return best;
    }
}
