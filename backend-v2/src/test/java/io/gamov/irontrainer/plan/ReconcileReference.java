package io.gamov.irontrainer.plan;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.util.IsoReference;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The full scan that defines the expected matches: every past workout looks at
 * every activity of its sport. Test oracle for {@link Reconcile}. */
final class ReconcileReference {

    private ReconcileReference() {}

    private static final Map<String, List<String>> MATCHES = Map.of(
            "Swim", List.of("Swim"),
            "Bike", List.of("Bike"),
            "Run", List.of("Run"),
            "Brick", List.of("Bike", "Run"));

    static Map<String, Object> match(List<PlannedWorkout> workouts, List<Activity> acts, LocalDate today) {
        Map<String, List<Activity>> bySport = new LinkedHashMap<>();
        for (Activity a : acts) {
            bySport.computeIfAbsent(a.sport, k -> new ArrayList<>()).add(a);
        }
        Set<Long> used = new HashSet<>();
        int completed = 0, skipped = 0, planned = 0;
        for (PlannedWorkout w : workouts) {
            LocalDate wdate = IsoReference.parseDate(w.date);
            if (wdate == null) {
                continue;
            }
            if (wdate.isAfter(today)) {
                if (!"planned".equals(w.status)) {
                    w.status = "planned";
                    w.matchedActivityId = null;
                }
                planned++;
                continue;
            }
            Activity match = bestMatch(w, wdate, bySport, used);
            if (match != null) {
                used.add(match.id);
                w.status = "completed";
                w.matchedActivityId = match.id;
                completed++;
            } else if (MATCHES.containsKey(w.sport)) {
                w.status = "skipped";
                w.matchedActivityId = null;
                skipped++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("completed", completed);
        out.put("skipped", skipped);
        out.put("upcoming", planned);
        return out;
    }

    private static Activity bestMatch(PlannedWorkout w, LocalDate wdate,
                                      Map<String, List<Activity>> bySport, Set<Long> used) {
        List<String> wanted = MATCHES.get(w.sport);
        if (wanted == null) {
            return null;
        }
        Activity best = null;
        int bestDiff = Integer.MAX_VALUE;
        double bestNegTss = Double.POSITIVE_INFINITY;
        for (String sport : wanted) {
            for (Activity a : bySport.getOrDefault(sport, List.of())) {
                if (used.contains(a.id)) {
                    continue;
                }
                LocalDate adate = IsoReference.parseDate(a.startDate);
                if (adate == null) {
                    continue;
                }
                int diff = Math.abs((int) (adate.toEpochDay() - wdate.toEpochDay()));
                if (diff > 1) {
                    continue;
                }
                double negTss = -(a.tss == null ? 0.0 : a.tss);
                if (diff < bestDiff || (diff == bestDiff && negTss < bestNegTss)) {
                    best = a;
                    bestDiff = diff;
                    bestNegTss = negTss;
                }
            }
        }
        return best;
    }
}
