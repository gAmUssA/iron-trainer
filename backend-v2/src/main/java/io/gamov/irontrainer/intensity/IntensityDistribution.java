package io.gamov.irontrainer.intensity;

import io.gamov.irontrainer.util.Iso;
import io.gamov.irontrainer.util.Py;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Weekly easy / moderate / hard split by session (rules and thresholds: ADR 0086). Pure functions. */
public final class IntensityDistribution {

    private IntensityDistribution() {}

    enum Band { EASY, MODERATE, HARD, UNCLASSIFIED }

    /** The stored fields one session is classified from. */
    record Session(String startDate, String sport, Double intensityFactor, String method) {}

    /** easyBelow is exclusive, hardFrom is inclusive; moderate is what lies between. */
    private record Cut(double easyBelow, double hardFrom) {}

    /** One Monday week. The percentages are null unless status is "ok". */
    record Week(String weekStart, boolean inProgress, String status,
                int easy, int moderate, int hard, int unclassified,
                Double easyPct, Double moderatePct, Double hardPct) {}

    // IF is a fraction of threshold power, speed or heart rate. The scales differ, so each has its cuts.
    private static final Cut POWER = new Cut(0.85, 0.95);
    private static final Cut RUN_PACE = new Cut(0.89, 0.96);
    private static final Cut SWIM_PACE = new Cut(0.95, 0.98);
    private static final Cut HEART_RATE = new Cut(0.90, 0.94);

    private static final int MIN_SESSIONS = 3;
    // Two thirds coverage and a 40% share keep moderate above 20% even if every unclassified session was easy.
    private static final int MIDDLE_HEAVY_PCT = 40;
    static final int SUSTAINED_WEEKS = 3;

    private static final Set<String> SPORTS = Set.of("Swim", "Bike", "Run");

    static Band classify(Session s) {
        Cut cut = cut(s.sport(), s.method());
        Double f = s.intensityFactor();
        if (cut == null || f == null || !(f > 0)) return Band.UNCLASSIFIED;
        if (f < cut.easyBelow()) return Band.EASY;
        return f < cut.hardFrom() ? Band.MODERATE : Band.HARD;
    }

    /** Null when the IF is a default or comes from estimated watts, so it measures nothing. */
    private static Cut cut(String sport, String method) {
        if (method == null) return null;
        return switch (method) {
            case "power" -> POWER;
            case "pace" -> "Swim".equals(sport) ? SWIM_PACE : RUN_PACE;
            case "hr" -> HEART_RATE;
            default -> null;
        };
    }

    /** The last {@code weeks} calendar weeks, oldest first, ending with the week of {@code today}. */
    static List<Week> weekly(List<Session> sessions, LocalDate today, int weeks) {
        LocalDate thisWeek = monday(today);
        Map<LocalDate, int[]> counts = new HashMap<>();
        for (Session s : sessions) {
            LocalDate day = Iso.parseDate(s.startDate());
            if (day == null || day.isAfter(today) || s.sport() == null || !SPORTS.contains(s.sport())) continue;
            counts.computeIfAbsent(monday(day), k -> new int[Band.values().length])[classify(s).ordinal()]++;
        }
        List<Week> out = new ArrayList<>();
        for (LocalDate w = firstWeek(today, weeks); !w.isAfter(thisWeek); w = w.plusWeeks(1)) {
            out.add(week(w, w.equals(thisWeek), counts.getOrDefault(w, new int[Band.values().length])));
        }
        return out;
    }

    /** Monday of the oldest week that {@link #weekly} reports. */
    static LocalDate firstWeek(LocalDate today, int weeks) {
        return monday(today).minusWeeks(weeks - 1L);
    }

    private static Week week(LocalDate start, boolean inProgress, int[] n) {
        int easy = n[Band.EASY.ordinal()];
        int moderate = n[Band.MODERATE.ordinal()];
        int hard = n[Band.HARD.ordinal()];
        int unclassified = n[Band.UNCLASSIFIED.ordinal()];
        int classified = easy + moderate + hard;
        int all = classified + unclassified;
        boolean ok = classified >= MIN_SESSIONS && 3 * classified >= 2 * all;
        String status = all == 0 ? "no_sessions" : ok ? "ok" : "insufficient_data";
        return new Week(start.toString(), inProgress, status, easy, moderate, hard, unclassified,
                ok ? pct(easy, classified) : null, ok ? pct(moderate, classified) : null,
                ok ? pct(hard, classified) : null);
    }

    /** A sentence when each of the last three full weeks was middle-heavy, else null. The current
     * week never counts, and a week without enough data ends the run. */
    static String middleHeavyReason(List<Session> sessions, LocalDate today) {
        int easy = 0;
        int moderate = 0;
        int classified = 0;
        for (Week w : weekly(sessions, today, SUSTAINED_WEEKS + 1)) {
            if (w.inProgress()) continue;
            int n = w.easy() + w.moderate() + w.hard();
            if (!"ok".equals(w.status()) || 100 * w.moderate() < MIDDLE_HEAVY_PCT * n) return null;
            easy += w.easy();
            moderate += w.moderate();
            classified += n;
        }
        return "Too much middle: in the last " + SUSTAINED_WEEKS + " full weeks, " + moderate + " of "
                + classified + " sessions were moderate and " + easy + (easy == 1 ? " was" : " were")
                + " easy. Aim for about 80% easy: slow the easy days down and save the effort for hard days.";
    }

    private static Double pct(int part, int whole) {
        return Py.round(100.0 * part / whole, 1);
    }

    private static LocalDate monday(LocalDate d) {
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
