package io.gamov.irontrainer.strava;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.util.Iso;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** The all-pairs clustering that defines the expected result: every activity is
 * compared with every member of every cluster. Test oracle for {@link Dedup}. */
final class DedupReference {

    private DedupReference() {}

    static List<List<Activity>> clusterDuplicates(List<Activity> activities) {
        List<Activity> ordered = new ArrayList<>(activities);
        ordered.sort(Comparator.comparing(a -> a.startDate == null ? "" : a.startDate));
        List<List<Activity>> clusters = new ArrayList<>();
        for (Activity act : ordered) {
            boolean placed = false;
            for (List<Activity> cluster : clusters) {
                if (cluster.stream().anyMatch(m -> sameEvent(act, m))) {
                    cluster.add(act);
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                List<Activity> c = new ArrayList<>();
                c.add(act);
                clusters.add(c);
            }
        }
        List<List<Activity>> dups = new ArrayList<>();
        for (List<Activity> c : clusters) if (c.size() > 1) dups.add(c);
        return dups;
    }

    private static boolean sameEvent(Activity a, Activity b) {
        if (!Objects.equals(a.sport, b.sport) || "Other".equals(a.sport)) return false;
        LocalDateTime sa = Iso.parseDateTime(a.startDate), sb = Iso.parseDateTime(b.startDate);
        if (sa == null || sb == null) return false;
        double gap = Math.abs(Duration.between(sa, sb).toNanos()) / 1e9;
        if (gap > 20 * 60) return false;
        long da = a.movingTime == null ? 0 : a.movingTime;
        long db = b.movingTime == null ? 0 : b.movingTime;
        if (da <= 0 || db <= 0) return gap <= 120;
        double ratio = (double) Math.min(da, db) / Math.max(da, db);
        return ratio >= 0.5;
    }
}
