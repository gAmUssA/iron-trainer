package io.gamov.irontrainer.dashboards;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.activity.SessionHalves;
import io.gamov.irontrainer.metrics.Metrics;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.util.Py;
import io.gamov.irontrainer.zones.HrZones;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Aerobic pace trend and execution checks (rules: ADR 0087; drift: ADR 0089). Pure
 * functions over session summaries: what a summary cannot answer is reported as unavailable or
 * unknown with a reason, never estimated. */
public final class ExecutionQuality {

    private ExecutionQuality() {}

    /** Half the width of the heart-rate band, in bpm. */
    static final int BAND_BPM = 5;
    static final int MIN_RUN_S = 20 * 60;
    static final double MAX_CLIMB_M_PER_KM = 20;
    /** Sec/km outside this range is a recording error or a walk. */
    static final double FASTEST_PACE = 150;
    static final double SLOWEST_PACE = 900;

    static final double MIN_DURATION_SHARE = 0.80;
    static final double MAX_DURATION_SHARE = 1.25;
    /** Allowed outside the planned range, for GPS and rounding. */
    static final double RANGE_TOLERANCE = 0.01;

    static final double MAX_STEADY_DRIFT_PCT = 5;
    static final double MAX_FILE_TIME_DIFFERENCE = 0.10;
    static final int RECENT_SESSIONS = 8;

    private static final Set<String> EASY = Set.of("easy", "recovery", "endurance");
    private static final Set<String> KEY = Set.of("tempo", "threshold", "vo2");
    private static final Set<String> KEY_SPORTS = Set.of("Swim", "Bike", "Run", "Brick");

    /** @param activities non-duplicate activities in start_date order
     * @param halves measured session halves by activity id, for the drift section only
     * @param planned the active plan's workouts in date order; null without an active plan
     * @param days chart window; 0 = full history */
    public static Map<String, Object> build(List<Activity> activities, List<PlannedWorkout> planned,
                                            Integer thresholdHr, Integer maxHr, LocalDate today, int days,
                                            Map<Long, SessionHalves> halves) {
        LocalDate from = days <= 0 ? LocalDate.MIN : today.minusDays(days - 1L);
        int[] easyHr = HrZones.hrRangeForIntensity("endurance", thresholdHr, maxHr);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("window_days", days);
        out.put("hr_basis", HrZones.hrZones(thresholdHr, maxHr).get("basis"));
        out.put("aerobic_pace", aerobicPace(activities, planned == null ? List.of() : planned, easyHr, today, from));
        out.put("easy_days", easyDays(activities, planned, easyHr, today, from));
        out.put("key_sessions", keySessions(activities, planned, today, from));
        out.put("hr_drift", hrDrift(activities, planned == null ? List.of() : planned, halves, today, from));
        return out;
    }

    // ── Pace at a fixed heart rate ────────────────────────────────────────────

    /** Weekly pace of the steady runs whose average heart rate sits in one fixed band. */
    private static Map<String, Object> aerobicPace(List<Activity> activities, List<PlannedWorkout> planned,
                                                   int[] easyHr, LocalDate today, LocalDate from) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (easyHr == null) {
            return unavailable(out, "no_hr_zones");
        }
        int mid = (int) Math.rint((easyHr[0] + easyHr[1]) / 2.0);
        int low = mid - BAND_BPM;
        int high = mid + BAND_BPM;

        Set<Long> hardIds = plannedHard(planned);
        LocalDate firstWeek = LocalDate.MIN.equals(from) ? null : monday(from);
        TreeMap<LocalDate, Week> weeks = new TreeMap<>();
        int runs = 0;
        int withoutHr = 0;
        int used = 0;
        for (Activity a : activities) {
            LocalDate d = Insights.day(a.startDate);
            if (d == null || d.isAfter(today) || !"Run".equals(a.sport)) {
                continue;
            }
            boolean inWindow = firstWeek == null || !d.isBefore(firstWeek);
            boolean hasHr = Py.truthy(a.avgHr);
            if (inWindow) {
                runs++;
                withoutHr += hasHr ? 0 : 1;
            }
            if (!hasHr || Math.round(a.avgHr) < low || Math.round(a.avgHr) > high
                    || hardIds.contains(a.id) || !steadyOutdoorRun(a)) {
                continue;
            }
            used += inWindow ? 1 : 0;
            weeks.computeIfAbsent(monday(d), k -> new Week()).add(a);
        }

        out.put("hr_low", low);
        out.put("hr_high", high);
        out.put("runs_total", runs);
        out.put("runs_without_hr", withoutHr);
        out.put("runs_used", used);
        if (used == 0) {
            return unavailable(out, runs == 0 ? "no_runs" : withoutHr == runs ? "no_hr_data" : "no_comparable_runs");
        }
        out.put("available", true);
        out.put("reason", null);

        // The verdict reads the full record, so a narrow window cannot flip it (ADR 0017).
        List<Map<String, Object>> points = new ArrayList<>();
        weeks.forEach((start, w) -> points.add(Map.of("date", start.toString(), "pace", w.pace())));
        Double change = Insights.slopePct(points, "pace", today);
        out.put("change_pct", change);
        out.put("verdict", Insights.verdict(change, false));

        List<Map<String, Object>> rows = new ArrayList<>();
        LocalDate start = firstWeek == null ? weeks.firstKey() : firstWeek;
        for (LocalDate wk = start; !wk.isAfter(today); wk = wk.plusWeeks(1)) {
            Week w = weeks.get(wk);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("week_start", wk.toString());
            row.put("pace", w == null ? null : Py.round(w.pace(), 1));
            row.put("avg_hr", w == null ? null : Math.round(w.heartbeats / w.seconds));
            row.put("runs", w == null ? 0 : w.runs);
            rows.add(row);
        }
        out.put("weeks", rows);
        return out;
    }

    /** One week's runs as a single total, so a long run counts for its length. */
    private static final class Week {
        double seconds;
        double metres;
        double heartbeats;
        int runs;

        void add(Activity a) {
            seconds += a.movingTime;
            metres += a.distance;
            heartbeats += a.avgHr * a.movingTime;
            runs++;
        }

        double pace() {
            return seconds / (metres / 1000);
        }
    }

    private static boolean steadyOutdoorRun(Activity a) {
        Double pace = paceOf(a);
        if (pace == null || indoor(a) || a.movingTime < MIN_RUN_S) {
            return false;
        }
        return pace >= FASTEST_PACE && pace <= SLOWEST_PACE
                && !hilly(a);
    }

    // ── Were easy days easy? ──────────────────────────────────────────────────

    /** Completed easy runs and rides against the top of the endurance heart-rate zone. */
    private static Map<String, Object> easyDays(List<Activity> activities, List<PlannedWorkout> planned,
                                                int[] easyHr, LocalDate today, LocalDate from) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (easyHr == null) {
            return unavailable(out, "no_hr_zones");
        }
        if (planned == null) {
            return unavailable(out, "no_plan");
        }
        int limit = easyHr[1];
        Map<Long, Activity> byId = byId(activities);
        int easy = 0;
        int unknown = 0;
        int tooHard = 0;
        int tooHardFaster = 0;
        int tooHardOnPace = 0;
        List<Map<String, Object>> sessions = new ArrayList<>();
        for (PlannedWorkout w : planned) {
            LocalDate d = Insights.day(w.date);
            if (d == null || d.isBefore(from) || d.isAfter(today) || !"completed".equals(w.status)
                    || !EASY.contains(intensity(w))
                    || !("Run".equals(w.sport) || "Bike".equals(w.sport))) {
                continue;
            }
            Activity a = byId.get(w.matchedActivityId);
            Double hr = a == null || !Py.truthy(a.avgHr) ? null : a.avgHr;
            Double pace = a == null || !"Run".equals(w.sport) || indoor(a) ? null : paceOf(a);
            PlannedRange range = pace == null ? null : PlannedRange.pace(w.structureJson);
            Boolean faster = range == null ? null : pace < range.low() * (1 - RANGE_TOLERANCE);

            String result;
            if (hr == null) {
                result = "unknown";
                unknown++;
            } else if (Math.round(hr) <= limit) {
                result = "easy";
                easy++;
            } else {
                result = "too_hard";
                tooHard++;
                if (Boolean.TRUE.equals(faster)) {
                    tooHardFaster++;
                } else if (faster != null) {
                    tooHardOnPace++;
                }
            }
            Map<String, Object> s = session(w, result,
                    hr != null ? null : a == null ? "activity_missing" : "no_hr_data");
            s.put("avg_hr", hr == null ? null : Math.round(hr));
            s.put("pace", pace == null ? null : Py.round(pace, 0));
            s.put("faster_than_planned", faster);
            sessions.add(s);
        }
        if (easy + tooHard == 0) {
            return unavailable(out, unknown == 0 ? "no_sessions" : "no_hr_data");
        }
        out.put("available", true);
        out.put("reason", null);
        out.put("hr_limit", limit);
        out.put("easy", easy);
        out.put("too_hard", tooHard);
        out.put("too_hard_faster_pace", tooHardFaster);
        out.put("too_hard_planned_pace", tooHardOnPace);
        out.put("unknown", unknown);
        out.put("recent", recent(sessions));
        return out;
    }

    // ── Did key sessions hit their intent? ────────────────────────────────────

    private record Verdict(String result, String reason) {}

    /** Tempo, threshold and VO2 sessions against the average their planned steps add up to. */
    private static Map<String, Object> keySessions(List<Activity> activities, List<PlannedWorkout> planned,
                                                   LocalDate today, LocalDate from) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (planned == null) {
            return unavailable(out, "no_plan");
        }
        Map<Long, Activity> byId = byId(activities);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String r : List.of("on_target", "too_easy", "too_hard", "short", "skipped", "unknown")) {
            counts.put(r, 0);
        }
        List<Map<String, Object>> sessions = new ArrayList<>();
        for (PlannedWorkout w : planned) {
            LocalDate d = Insights.day(w.date);
            // Matching marks today's session skipped until it is done, so today counts only once completed.
            if (d == null || d.isBefore(from) || d.isAfter(today)
                    || (d.equals(today) && !"completed".equals(w.status))
                    || !KEY.contains(intensity(w)) || !KEY_SPORTS.contains(w.sport)) {
                continue;
            }
            Verdict v = judge(w, byId.get(w.matchedActivityId));
            counts.merge(v.result(), 1, Integer::sum);
            sessions.add(session(w, v.result(), v.reason()));
        }
        if (sessions.isEmpty()) {
            return unavailable(out, "no_sessions");
        }
        out.put("available", true);
        out.put("reason", null);
        out.putAll(counts);
        out.put("recent", recent(sessions));
        return out;
    }

    private static Verdict judge(PlannedWorkout w, Activity a) {
        if ("skipped".equals(w.status)) {
            return new Verdict("skipped", null);
        }
        if (!"completed".equals(w.status)) {
            return unknown("not_matched");
        }
        if (a == null) {
            return unknown("activity_missing");
        }
        return switch (w.sport) {
            case "Run" -> judgeRun(w, a);
            case "Bike" -> judgeRide(w, a);
            case "Swim" -> unknown("swim_rest");
            default -> unknown("brick");
        };
    }

    private static Verdict judgeRun(PlannedWorkout w, Activity a) {
        PlannedRange range = PlannedRange.pace(w.structureJson);
        if (range == null) {
            return unknown("no_target");
        }
        if (indoor(a)) {
            return unknown("indoor_pace");
        }
        Double pace = paceOf(a);
        if (pace == null) {
            return unknown("no_pace_data");
        }
        // A higher pace number is slower, so the two ends swap.
        return compare(range, a.movingTime, range.high() / pace, range.low() / pace,
                range.warmupEnd() == null ? null : range.warmupEnd() / pace);
    }

    private static Verdict judgeRide(PlannedWorkout w, Activity a) {
        boolean weighted = Py.truthy(a.weightedPower);
        PlannedRange range = weighted ? PlannedRange.weightedPower(w.structureJson)
                : PlannedRange.averagePower(w.structureJson);
        if (range == null) {
            return unknown("no_target");
        }
        Double power = weighted ? a.weightedPower : a.avgPower;
        if (!Py.truthy(power) || !Metrics.measuredPower(a.hasPowerMeter) || a.movingTime == null) {
            return unknown("no_power_data");
        }
        return compare(range, a.movingTime, power / range.low(), power / range.high(),
                range.warmupEnd() == null ? null : power / range.warmupEnd());
    }

    /** @param vsEasyEnd effort relative to the easy end of the range; below 1 is too easy
     * @param vsHardEnd effort relative to the hard end; above 1 is too hard
     * @param vsWarmup effort relative to the hard end of the warm-up; null without one */
    private static Verdict compare(PlannedRange range, int movingS, double vsEasyEnd, double vsHardEnd,
                                   Double vsWarmup) {
        double share = (double) movingS / range.durationS();
        if (share < MIN_DURATION_SHARE) {
            return new Verdict("short", null);
        }
        if (share > MAX_DURATION_SHARE) {
            return unknown("longer_than_planned");
        }
        if (vsEasyEnd < 1 - RANGE_TOLERANCE) {
            return new Verdict("too_easy", null);
        }
        if (vsHardEnd > 1 + RANGE_TOLERANCE) {
            return new Verdict("too_hard", null);
        }
        // Mostly-easy sessions with a short hard part: the average cannot show that part was done.
        return vsWarmup != null && vsWarmup <= 1 + RANGE_TOLERANCE ? unknown("close_to_easy")
                : new Verdict("on_target", null);
    }

    private static Verdict unknown(String reason) {
        return new Verdict("unknown", reason);
    }

    // ── Heart-rate drift ──────────────────────────────────────────────────────

    /** The second half of each long session against its first half, from the archive file
     * of that session (ADR 0089). Session averages never stand in for a missing file. */
    private static Map<String, Object> hrDrift(List<Activity> activities, List<PlannedWorkout> planned,
                                               Map<Long, SessionHalves> halves, LocalDate today, LocalDate from) {
        Set<Long> hardIds = plannedHard(planned);
        int imported = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String r : List.of("steady", "drifted", "unknown")) {
            counts.put(r, 0);
        }
        List<Map<String, Object>> sessions = new ArrayList<>();
        for (Activity a : activities) {
            LocalDate d = Insights.day(a.startDate);
            if (d == null || d.isBefore(from) || d.isAfter(today) || !SessionHalves.isLong(a.sport, a.movingTime)) {
                continue;
            }
            SessionHalves h = halves.get(a.id);
            imported += h == null ? 0 : 1;
            String reason = noDriftReason(a, h, hardIds);
            Double drift = reason != null ? null
                    : Py.round(SessionHalves.driftPct(h.hrFirst(), h.hrSecond(), h.outputFirst(), h.outputSecond()), 1);
            String result = drift == null ? "unknown" : drift > MAX_STEADY_DRIFT_PCT ? "drifted" : "steady";
            counts.merge(result, 1, Integer::sum);

            Map<String, Object> s = new LinkedHashMap<>();
            s.put("date", d.toString());
            s.put("sport", a.sport);
            s.put("title", a.name);
            s.put("result", result);
            s.put("reason", reason);
            s.put("drift_pct", drift);
            s.put("hr_first", drift == null ? null : Math.round(h.hrFirst()));
            s.put("hr_second", drift == null ? null : Math.round(h.hrSecond()));
            sessions.add(s);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("reason", null);
        out.put("long_sessions", sessions.size());
        out.putAll(counts);
        out.put("recent", recent(sessions));
        if (sessions.isEmpty()) {
            return unavailable(out, "no_sessions");
        }
        if (imported == 0) {
            return unavailable(out, "no_session_files");
        }
        return counts.get("unknown") == sessions.size() ? unavailable(out, "no_comparable_sessions") : out;
    }

    /** Null when the two halves of the session can be compared. */
    private static String noDriftReason(Activity a, SessionHalves h, Set<Long> hardIds) {
        if (h == null || !h.sport().equals(a.sport)) {
            return "no_session_file";
        }
        if (hardIds.contains(a.id)) {
            return "planned_hard";
        }
        if ("Run".equals(a.sport) && indoor(a)) {
            return "indoor_pace";
        }
        if ("Run".equals(a.sport) && hilly(a)) {
            return "hilly";
        }
        if ("Bike".equals(a.sport) && !Metrics.measuredPower(a.hasPowerMeter)) {
            return "no_power_data";
        }
        // A shared multisport file, a cut-off file, or an activity cropped after the import.
        if (h.reason() == null
                && Math.abs((double) h.movingS() / a.movingTime - 1) > MAX_FILE_TIME_DIFFERENCE) {
            return "file_mismatch";
        }
        return h.reason();
    }

    // ── Shared ────────────────────────────────────────────────────────────────

    private static Map<String, Object> unavailable(Map<String, Object> out, String reason) {
        out.put("available", false);
        out.put("reason", reason);
        return out;
    }

    private static Map<String, Object> session(PlannedWorkout w, String result, String reason) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("date", w.date);
        s.put("sport", w.sport);
        s.put("title", w.title);
        s.put("result", result);
        s.put("reason", reason);
        return s;
    }

    /** AI-written plans vary the case; an empty string matches no intensity. */
    private static String intensity(PlannedWorkout w) {
        return w.intensity == null ? "" : w.intensity.strip().toLowerCase(Locale.ROOT);
    }

    /** The newest sessions, newest first. */
    private static List<Map<String, Object>> recent(List<Map<String, Object>> sessions) {
        return sessions.reversed().stream().limit(RECENT_SESSIONS).toList();
    }

    private static Map<Long, Activity> byId(List<Activity> activities) {
        Map<Long, Activity> out = new HashMap<>();
        for (Activity a : activities) {
            out.put(a.id, a);
        }
        return out;
    }

    /** Sec/km, or null without a distance and a time. */
    private static Double paceOf(Activity a) {
        return a.movingTime == null || a.movingTime <= 0 || !Py.truthy(a.distance)
                ? null : a.movingTime / (a.distance / 1000);
    }

    private static boolean hilly(Activity a) {
        return a.elevationGain != null && Py.truthy(a.distance)
                && a.elevationGain / (a.distance / 1000) > MAX_CLIMB_M_PER_KM;
    }

    /** Activities matched to a session that the plan did not mean to be easy. */
    private static Set<Long> plannedHard(List<PlannedWorkout> planned) {
        Set<Long> out = new HashSet<>();
        for (PlannedWorkout w : planned) {
            if (w.matchedActivityId != null && w.intensity != null && !EASY.contains(intensity(w))) {
                out.add(w.matchedActivityId);
            }
        }
        return out;
    }

    /** Treadmill distance is an estimate, so its pace is not compared with anything. */
    private static boolean indoor(Activity a) {
        return a.indoor != null && a.indoor == 1;
    }

    private static LocalDate monday(LocalDate d) {
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
