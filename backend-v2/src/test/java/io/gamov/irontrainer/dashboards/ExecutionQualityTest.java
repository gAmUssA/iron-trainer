package io.gamov.irontrainer.dashboards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.activity.SessionHalves;
import io.gamov.irontrainer.plan.PlanTemplate;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.util.PyJson;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Threshold HR 160 gives an endurance zone of 130-143 bpm, so the fixed band is 131-141. */
class ExecutionQualityTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 17);   // a Wednesday
    private static final LocalDate MONDAY = LocalDate.of(2026, 6, 15);
    private static final int LTHR = 160;

    private final List<Activity> activities = new ArrayList<>();
    private final List<PlannedWorkout> planned = new ArrayList<>();
    private final Map<Long, SessionHalves> halves = new HashMap<>();
    private long nextId = 1;

    // ── Pace at a fixed heart rate ────────────────────────────────────────────

    @Test
    void weeklyPaceIsTotalTimeOverTotalDistance() {
        run(MONDAY, 3000, 10_000, 136.0);              // 5:00/km
        run(MONDAY.plusDays(1), 1800, 5_000, 131.0);   // 6:00/km
        Map<String, Object> pace = section("aerobic_pace", 7);

        assertEquals(131, pace.get("hr_low"));
        assertEquals(141, pace.get("hr_high"));
        assertEquals(2, pace.get("runs_used"));
        Map<String, Object> week = last(pace, "weeks");
        assertEquals("2026-06-15", week.get("week_start"));
        assertEquals(320.0, week.get("pace"));
        assertEquals(134L, week.get("avg_hr"));
        assertEquals(2, week.get("runs"));
    }

    @Test
    void aWeekWithoutAComparableRunIsAGapNotAnEstimate() {
        run(MONDAY.minusWeeks(2), 3000, 10_000, 136.0);
        run(MONDAY, 3000, 10_000, 136.0);
        List<Map<String, Object>> weeks = rows(section("aerobic_pace", 0), "weeks");
        assertEquals(3, weeks.size());
        assertNull(weeks.get(1).get("pace"));
        assertEquals(0, weeks.get(1).get("runs"));
    }

    @Test
    void bandEdgesCountAndOneBeatOutsideDoesNot() {
        run(MONDAY, 3000, 10_000, 131.0);
        run(MONDAY, 3000, 10_000, 141.4);
        run(MONDAY, 3000, 10_000, 130.4);
        run(MONDAY, 3000, 10_000, 142.0);
        assertEquals(2, section("aerobic_pace", 7).get("runs_used"));
    }

    @Test
    void runsWhosePaceIsNotComparableAreLeftOut() {
        run(MONDAY, 1199, 4_000, 136.0);                              // too short
        run(MONDAY, 3000, 10_000, 136.0).indoor = 1;
        run(MONDAY, 3000, 10_000, 136.0).elevationGain = 201.0;       // over 20 m per km
        run(MONDAY, 3600, 2_000, 136.0);                              // 30:00/km
        run(MONDAY, 3000, 0, 136.0);
        run(MONDAY.plusDays(3), 3000, 10_000, 136.0);                 // after today
        plan(MONDAY, "Run", "threshold", "completed", run(MONDAY, 3000, 10_000, 136.0), null);
        ride(MONDAY, 3600, 200.0, 136.0);
        Map<String, Object> pace = section("aerobic_pace", 7);
        assertEquals(false, pace.get("available"));
        assertEquals("no_comparable_runs", pace.get("reason"));

        run(MONDAY, 1200, 4_000, 136.0).elevationGain = 80.0;         // exactly at both limits
        assertEquals(1, section("aerobic_pace", 7).get("runs_used"));
    }

    @Test
    void missingInputsAreNamed() {
        assertEquals("no_runs", section("aerobic_pace", 7).get("reason"));
        run(MONDAY, 3000, 10_000, null);
        Map<String, Object> pace = section("aerobic_pace", 7);
        assertEquals("no_hr_data", pace.get("reason"));
        assertEquals(1, pace.get("runs_without_hr"));
        assertFalse(pace.containsKey("weeks"));

        Map<String, Object> all = ExecutionQuality.build(activities, planned, null, null, TODAY, 7, halves);
        assertNull(all.get("hr_basis"));
        assertEquals("no_hr_zones", map(all, "aerobic_pace").get("reason"));
        assertEquals("no_hr_zones", map(all, "easy_days").get("reason"));
    }

    @Test
    void maxHeartRateIsTheFallbackBasis() {
        run(MONDAY, 3000, 10_000, 124.0);
        Map<String, Object> all = ExecutionQuality.build(activities, planned, null, 190, TODAY, 7, halves);
        assertEquals("max_hr", all.get("hr_basis"));
        assertEquals(1, map(all, "aerobic_pace").get("runs_used"));
    }

    @Test
    void verdictNeedsFourWeeksAndIgnoresTheChartWindow() {
        for (int week = 3; week >= 1; week--) {
            run(MONDAY.minusWeeks(week), 2700 + 60 * week, 9_000, 136.0);
        }
        assertEquals("insufficient data", section("aerobic_pace", 0).get("verdict"));

        run(MONDAY, 2700, 9_000, 136.0);   // each week 60 s faster over 9 km
        Map<String, Object> narrow = section("aerobic_pace", 3);
        assertEquals("improving", narrow.get("verdict"));
        assertEquals(-6.5, narrow.get("change_pct"));
        assertEquals(1, narrow.get("runs_used"));
        assertEquals(1, rows(narrow, "weeks").size());
    }

    // ── Easy days ─────────────────────────────────────────────────────────────

    @Test
    void easyDaysAreJudgedByHeartRateWithPaceAsContext() {
        String steps = paceSteps(3000, 330, 360);
        plan(MONDAY.minusDays(4), "Run", "endurance", "completed", run(MONDAY, 3000, 8_700, 143.4), steps);
        plan(MONDAY.minusDays(3), "Run", "Easy", "completed", run(MONDAY, 3000, 10_000, 150.0), steps);     // 5:00/km
        plan(MONDAY.minusDays(2), "Run", "recovery", "completed", run(MONDAY, 3000, 8_700, 144.0), steps);  // 5:45/km
        plan(MONDAY.minusDays(1), "Bike", "endurance", "completed", ride(MONDAY, 3600, 150.0, 144.0), null);
        plan(MONDAY, "Run", "endurance", "completed", run(MONDAY, 3000, 8_700, null), steps);
        plan(MONDAY, "Run", "endurance", "skipped", null, steps);
        plan(MONDAY, "Run", "threshold", "completed", run(MONDAY, 3000, 10_000, 160.0), steps);
        plan(MONDAY, "Swim", "endurance", "completed", run(MONDAY, 3000, 2_000, 120.0), null);

        Map<String, Object> easy = section("easy_days", 30);
        assertEquals(143, easy.get("hr_limit"));
        assertEquals(1, easy.get("easy"));
        assertEquals(3, easy.get("too_hard"));
        assertEquals(1, easy.get("too_hard_faster_pace"));
        assertEquals(1, easy.get("too_hard_planned_pace"));
        assertEquals(1, easy.get("unknown"));

        List<Map<String, Object>> recent = rows(easy, "recent");
        assertEquals(5, recent.size());
        assertEquals("unknown", recent.get(0).get("result"));
        assertEquals("no_hr_data", recent.get(0).get("reason"));
        assertNull(recent.get(1).get("pace"));
        assertEquals("easy", recent.get(4).get("result"));
        assertEquals(345.0, recent.get(4).get("pace"));
    }

    @Test
    void easyDaysWithoutEvidenceAreUnavailable() {
        Map<String, Object> noPlan = ExecutionQuality.build(activities, null, LTHR, null, TODAY, 30, halves);
        assertEquals("no_plan", map(noPlan, "easy_days").get("reason"));
        assertEquals("no_plan", map(noPlan, "key_sessions").get("reason"));
        assertEquals("no_sessions", section("easy_days", 30).get("reason"));

        plan(MONDAY, "Run", "endurance", "completed", null, null);
        assertEquals("no_hr_data", section("easy_days", 30).get("reason"));
    }

    // ── Key sessions ──────────────────────────────────────────────────────────

    /** Every hard run and ride the template writes: easy effort throughout is never credited,
     * and doing it as prescribed is never called a miss. */
    @Test
    void anEasySessionNeverPassesForAPlannedHardOne() {
        Map<String, Integer> asPrescribed = new java.util.TreeMap<>();
        for (String phase : List.of("base", "build")) {
            for (double hours : new double[] {5, 8, 12}) {
                List<Map<String, Object>> week = PlanTemplate.expandWeek(
                        Map.of("week_start", "2026-06-01", "target_hours", hours, "phase", phase),
                        Map.of("ftp", 250.0, "threshold_pace_run", 280.0, "css_swim", 100.0), null);
                for (Map<String, Object> w : week) {
                    String sport = (String) w.get("sport");
                    if ("endurance".equals(w.get("intensity")) || "Swim".equals(sport)) {
                        continue;
                    }
                    String steps = PyJson.dumps(w.get("steps"));
                    int seconds = (Integer) w.get("duration_s");
                    boolean run = "Run".equals(sport);
                    // The endurance target: 115-125 % of threshold pace, 65-75 % of FTP.
                    for (double easy : run ? new double[] {350, 336, 322} : new double[] {163, 175, 187}) {
                        String r = result(sport, seconds, easy, steps);
                        assertTrue(r.equals("too_easy") || r.equals("unknown"), sport + " at " + easy + ": " + r);
                    }
                    if ("Brick".equals(sport)) {
                        assertNull(PlannedRange.weightedPower(steps));
                        assertNull(PlannedRange.pace(steps));
                        assertEquals("unknown", result(sport, seconds, 250, steps));
                        asPrescribed.merge(w.get("intensity") + " Brick unknown", 1, Integer::sum);
                        continue;
                    }
                    PlannedRange range = run ? PlannedRange.pace(steps) : PlannedRange.weightedPower(steps);
                    String r = result(sport, seconds, (range.low() + range.high()) / 2, steps);
                    asPrescribed.merge(w.get("intensity") + " " + sport + " " + r, 1, Integer::sum);
                }
            }
        }
        assertEquals(Map.of("threshold Run on_target", 3, "threshold Bike on_target", 3,
                "tempo Run on_target", 1, "tempo Run unknown", 2, "tempo Bike unknown", 3,
                "tempo Brick unknown", 3), asPrescribed);
    }

    @Test
    void harderShorterAndLongerThanPlannedAreToldApart() {
        String steps = paceSteps(3000, 280, 300);
        assertEquals("too_hard", result("Run", 3000, 270, steps));
        assertEquals("on_target", result("Run", 3000, 278, steps));
        assertEquals("on_target", result("Run", 3000, 302, steps));
        assertEquals("too_easy", result("Run", 3000, 310, steps));
        assertEquals("on_target", result("Run", 2400, 290, steps));
        assertEquals("short", result("Run", 2399, 290, steps));
        assertEquals("on_target", result("Run", 3750, 290, steps));
        assertEquals("unknown", result("Run", 3751, 290, steps));
    }

    @Test
    void aSessionThatCannotBeComparedIsUnknownWithAReason() {
        String pace = paceSteps(3000, 280, 300);
        String power = steps("power", "W", 3000, 240, 260);
        plan(MONDAY.minusDays(9), "Run", "tempo", "planned", null, pace);
        plan(MONDAY.minusDays(8), "Run", "tempo", "completed", null, pace);
        plan(MONDAY.minusDays(7), "Swim", "threshold", "completed", run(MONDAY, 3000, 3_000, 150.0), null);
        plan(MONDAY.minusDays(6), "Brick", "tempo", "completed", ride(MONDAY, 3000, 250.0, 150.0), power);
        plan(MONDAY.minusDays(5), "Run", "tempo", "completed", run(MONDAY, 3000, 10_000, 150.0),
                steps("hr", "bpm", 3000, 144, 149));
        Activity treadmill = run(MONDAY, 3000, 10_300, 150.0);
        treadmill.indoor = 1;
        plan(MONDAY.minusDays(4), "Run", "tempo", "completed", treadmill, pace);
        Activity estimated = ride(MONDAY, 3000, 250.0, 150.0);
        estimated.hasPowerMeter = 0;
        plan(MONDAY.minusDays(3), "Bike", "vo2", "completed", estimated, power);
        plan(MONDAY.minusDays(2), "Run", "tempo", "completed", run(MONDAY, 3000, 10_000, 150.0), "not json");

        Map<String, Object> key = section("key_sessions", 30);
        assertEquals(8, key.get("unknown"));
        assertEquals(0, key.get("on_target"));
        assertEquals(List.of("no_target", "no_power_data", "indoor_pace", "no_target", "brick", "swim_rest",
                        "activity_missing", "not_matched"),
                rows(key, "recent").stream().map(s -> s.get("reason")).toList());
    }

    @Test
    void todaysSessionIsNotSkippedUntilTheDayIsOver() {
        plan(TODAY, "Run", "tempo", "skipped", null, null);
        assertEquals("no_sessions", section("key_sessions", 30).get("reason"));
        plan(TODAY.minusDays(1), "Run", "tempo", "skipped", null, null);
        assertEquals(1, section("key_sessions", 30).get("skipped"));
    }

    @Test
    void averagePowerIsComparedWithTheAverageOfTheSteps() {
        String steps = "[" + step("power", "W", 1800, 300, 300) + "," + step("power", "W", 1800, 100, 100) + "]";
        assertEquals(200, PlannedRange.averagePower(steps).low(), 1e-6);
        assertEquals(253.04, PlannedRange.weightedPower(steps).low(), 0.01);
        Activity a = ride(MONDAY, 3600, null, 150.0);
        a.avgPower = 200.0;
        plan(MONDAY, "Bike", "threshold", "completed", a, steps);
        assertEquals(1, section("key_sessions", 30).get("on_target"));
    }

    // ── Heart-rate drift ──────────────────────────────────────────────────────

    @Test
    void sessionAveragesNeverBecomeDrift() {
        run(MONDAY, 4500, 14_000, 140.0).maxHr = 171.0;
        run(MONDAY, 4499, 14_000, 140.0);
        ride(MONDAY, 7200, 180.0, 135.0);
        ride(MONDAY, 7199, 180.0, 135.0);
        run(MONDAY.minusDays(60), 9000, 25_000, 140.0);
        Map<String, Object> drift = section("hr_drift", 30);
        assertEquals("no_session_files", drift.get("reason"));
        assertEquals(2, drift.get("long_sessions"));
        for (Map<String, Object> s : rows(drift, "recent")) {
            assertEquals("no_session_file", s.get("reason"));
            assertNull(s.get("drift_pct"));
        }
    }

    @Test
    void driftOfFivePercentIsSteadyAndMoreIsNot() {
        run(MONDAY.minusDays(1), 6000, 18_000, 143.0);
        measured(run(MONDAY, 6000, 18_000, 143.0), 6000, null, 200, 190);
        measured(run(MONDAY.plusDays(1), 6000, 18_000, 143.0), 6000, null, 200, 189.8);
        measured(run(MONDAY.plusDays(2), 6000, 18_000, 143.0), 6000, null, 200, 204);
        Map<String, Object> drift = section("hr_drift", 30);
        assertEquals(true, drift.get("available"));
        assertEquals(List.of(4, 2, 1, 1), List.of(drift.get("long_sessions"), drift.get("steady"),
                drift.get("drifted"), drift.get("unknown")));
        assertEquals(List.of(-2.0, 5.1, 5.0), rows(drift, "recent").subList(0, 3).stream()
                .map(s -> s.get("drift_pct")).toList());
        assertEquals(140L, rows(drift, "recent").getFirst().get("hr_first"));
    }

    @Test
    void sessionsThatAreNotComparableSayWhy() {
        assertEquals("long_pauses", driftReason(run(MONDAY, 6000, 18_000, 143.0), 6000, "long_pauses"));
        assertEquals("file_mismatch", driftReason(run(MONDAY, 6000, 18_000, 143.0), 6700, null));
        assertEquals("file_mismatch", driftReason(run(MONDAY, 6000, 18_000, 143.0), 5300, null));
        assertNull(driftReason(run(MONDAY, 6000, 18_000, 143.0), 6500, null));

        Activity treadmill = run(MONDAY, 6000, 18_000, 143.0);
        treadmill.indoor = 1;
        assertEquals("indoor_pace", driftReason(treadmill, 6000, null));
        Activity hilly = run(MONDAY, 6000, 18_000, 143.0);
        hilly.elevationGain = 400.0;
        assertEquals("hilly", driftReason(hilly, 6000, null));
        Activity estimated = ride(MONDAY, 7200, 180.0, 135.0);
        estimated.hasPowerMeter = 0;
        assertEquals("no_power_data", driftReason(estimated, 7200, null));
        Activity trainer = ride(MONDAY, 7200, 180.0, 135.0);
        trainer.indoor = 1;
        assertNull(driftReason(trainer, 7200, null));

        Activity race = run(MONDAY, 6000, 18_000, 143.0);
        plan(MONDAY, "Run", "threshold", "completed", race, null);
        assertEquals("planned_hard", driftReason(race, 6000, null));

        Activity nowARide = run(MONDAY, 7200, 18_000, 143.0);
        measured(nowARide, 7200, null, 200, 200);
        nowARide.sport = "Bike";
        activities.clear();
        activities.add(nowARide);
        assertEquals("no_session_file", last(section("hr_drift", 30), "recent").get("reason"));
    }

    @Test
    void driftWithoutLongOrComparableSessionsIsUnavailable() {
        assertEquals("no_sessions", section("hr_drift", 30).get("reason"));
        measured(run(MONDAY, 6000, 18_000, 143.0), 6000, "recording_gaps", 0, 0);
        run(MONDAY, 6000, 18_000, 143.0);
        Map<String, Object> drift = section("hr_drift", 30);
        assertEquals("no_comparable_sessions", drift.get("reason"));
        assertEquals(false, drift.get("available"));
        assertEquals(2, drift.get("unknown"));
    }

    // ── Fixtures ──────────────────────────────────────────────────────────────

    /** Same heart rate in both halves, so the drift is the loss of output. */
    private void measured(Activity a, int movingS, String reason, double first, double second) {
        halves.put(a.id, reason != null ? new SessionHalves(a.sport, movingS, reason, null, null, null, null)
                : new SessionHalves(a.sport, movingS, null, 140.0, 140.0, first, second));
    }

    private String driftReason(Activity a, int movingS, String reason) {
        activities.clear();
        activities.add(a);
        measured(a, movingS, reason, 200, 200);
        return (String) last(section("hr_drift", 30), "recent").get("reason");
    }

    private Map<String, Object> section(String name, int days) {
        return map(ExecutionQuality.build(activities, planned, LTHR, null, TODAY, days, halves), name);
    }

    /** The result of one key session done at the given average: sec/km for a run, watts for a ride. */
    private static String result(String sport, int seconds, double average, String steps) {
        ExecutionQualityTest one = new ExecutionQualityTest();
        Activity a = "Run".equals(sport) ? one.run(MONDAY, seconds, seconds / average * 1000, 150.0)
                : one.ride(MONDAY, seconds, average, 150.0);
        one.plan(MONDAY, sport, "threshold", "completed", a, steps);
        Map<String, Object> key = one.section("key_sessions", 30);
        assertTrue((Boolean) key.get("available"));
        return (String) last(key, "recent").get("result");
    }

    private Activity run(LocalDate date, int seconds, double metres, Double hr) {
        Activity a = activity("Run", date, seconds, hr);
        a.distance = metres;
        return a;
    }

    private Activity ride(LocalDate date, int seconds, Double watts, Double hr) {
        Activity a = activity("Bike", date, seconds, hr);
        a.weightedPower = watts;
        a.hasPowerMeter = 1;
        return a;
    }

    private Activity activity(String sport, LocalDate date, int seconds, Double hr) {
        Activity a = new Activity();
        a.id = nextId++;
        a.sport = sport;
        a.startDate = date + "T07:00:00Z";
        a.movingTime = seconds;
        a.avgHr = hr;
        activities.add(a);
        return a;
    }

    private void plan(LocalDate date, String sport, String intensity, String status, Activity done, String steps) {
        PlannedWorkout w = new PlannedWorkout();
        w.date = date.toString();
        w.sport = sport;
        w.title = sport + " " + intensity;
        w.intensity = intensity;
        w.status = status;
        w.matchedActivityId = done == null ? null : done.id;
        w.structureJson = steps;
        planned.add(w);
    }

    private static String paceSteps(int seconds, int fast, int slow) {
        return steps("pace", "sec_per_km", seconds, fast, slow);
    }

    private static String steps(String type, String unit, int seconds, int low, int high) {
        return "[" + step(type, unit, seconds, low, high) + "]";
    }

    private static String step(String type, String unit, int seconds, int low, int high) {
        return "{\"type\":\"steady\",\"duration_s\":" + seconds + ",\"target\":{\"type\":\"" + type
                + "\",\"unit\":\"" + unit + "\",\"low\":" + low + ",\"high\":" + high + "}}";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> from, String key) {
        return (Map<String, Object>) from.get(key);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> from, String key) {
        return (List<Map<String, Object>>) from.get(key);
    }

    private static Map<String, Object> last(Map<String, Object> from, String key) {
        return rows(from, key).getLast();
    }
}
