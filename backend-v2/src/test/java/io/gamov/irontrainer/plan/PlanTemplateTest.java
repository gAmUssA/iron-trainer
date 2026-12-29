package io.gamov.irontrainer.plan;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Deterministic plan engine: season shape, sessions and safety limits (ADR 0070). */
class PlanTemplateTest {

    @Test
    @SuppressWarnings("unchecked")
    void buildSeasonSkeleton() {
        // Mon 2026-03-02 → race Sat 2026-09-26. race_monday = 2026-09-21.
        Map<String, Object> season = PlanTemplate.buildSeason(
                LocalDate.parse("2026-03-02"), LocalDate.parse("2026-09-26"), 8.0);
        List<Map<String, Object>> weeks = (List<Map<String, Object>>) season.get("weeks");

        assertEquals("2026-03-02", weeks.get(0).get("week_start"));   // monday_of(start)
        assertEquals("2026-03-02", season.get("start_date"));
        assertEquals("IRONMAN 70.3", season.get("race_name"));
        int n = weeks.size();
        assertTrue(n >= 4);
        // last 2 weeks = taper; week 4 (i=3) = recovery (i%4==3, not taper).
        assertEquals("taper", weeks.get(n - 1).get("phase"));
        assertEquals("taper", weeks.get(n - 2).get("phase"));
        assertEquals(true, weeks.get(3).get("is_recovery"));
        // week 1: base, starts at the target hours
        assertEquals("base", weeks.get(0).get("phase"));
        assertEquals(8.0, ((Number) weeks.get(0).get("target_hours")).doubleValue(), 1e-9);
        assertEquals(480.0, ((Number) weeks.get(0).get("target_tss")).doubleValue(), 1e-9);
        assertTrue(((String) season.get("summary")).startsWith(n + "-week 70.3 build:"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void expandWeekBikeThresholdWithPower() {
        Map<String, Object> week = Map.of(
                "week_start", "2026-03-02", "target_hours", 8.0, "is_recovery", false, "phase", "build");
        Map<String, Object> profile = Map.of(
                "ftp", 250.0, "threshold_hr", 160, "max_hr", 185, "threshold_pace_run", 300.0, "css_swim", 95.0);

        List<Map<String, Object>> wos = PlanTemplate.expandWeek(week, profile, null);
        assertEquals(6, wos.size());

        Map<String, Object> bike = wos.get(1);   // ("Bike", 1, bike_h*0.30, threshold, "Bike intervals")
        assertEquals("Bike", bike.get("sport"));
        assertEquals("threshold", bike.get("intensity"));
        assertEquals(4320, ((Number) bike.get("duration_s")).intValue());   // int(8*0.5*0.30*3600)
        // 18 min easy at 0.70, 3 x 10 min at 1.00, recoveries and the easy remainder.
        assertTrue(((Number) bike.get("planned_tss")).doubleValue() < 85, bike.get("planned_tss").toString());
        assertTrue(((String) bike.get("description")).contains("Z4 · HR 150–159 bpm"), bike.get("description").toString());

        List<Map<String, Object>> steps = (List<Map<String, Object>>) bike.get("steps");
        assertEquals(600, steps.get(1).get("duration_s"));
        assertEquals("recovery", steps.get(2).get("type"));
        Map<String, Object> steady = (Map<String, Object>) steps.get(1).get("target");
        assertEquals("power", steady.get("type"));
        assertEquals("W", steady.get("unit"));
        assertEquals(238L, steady.get("low"));    // round(250*0.95)=round(237.5) HALF_EVEN → 238
        assertEquals(262L, steady.get("high"));   // round(250*1.05)=round(262.5) HALF_EVEN → 262
        Map<String, Object> warm = (Map<String, Object>) steps.get(0).get("target");
        assertEquals(162L, warm.get("low"));       // endurance round(250*0.65)=round(162.5) → 162
        assertEquals(188L, warm.get("high"));      // round(250*0.75)=round(187.5) → 188
    }

    @Test
    @SuppressWarnings("unchecked")
    void expandWeekSwimModelsRestAndDiscountsDistance() {
        // bean gy48: a swim's main set is swum with rest, so prescribed distance
        // must reflect metres actually swum, not the whole session priced as one
        // continuous swim.
        Map<String, Object> week = Map.of(
                "week_start", "2026-03-02", "target_hours", 8.0, "is_recovery", false, "phase", "build");
        Map<String, Object> profile = Map.of("css_swim", 95.0);
        List<Map<String, Object>> wos = PlanTemplate.expandWeek(week, profile, null);

        Map<String, Object> swim = wos.stream()
                .filter(w -> "Swim".equals(w.get("sport")))
                .findFirst().orElseThrow();

        // A rest interval is modelled: warmup, steady, rest, cooldown.
        List<Map<String, Object>> steps = (List<Map<String, Object>>) swim.get("steps");
        assertEquals(4, steps.size());
        assertEquals("rest", steps.get(2).get("type"));
        assertEquals("open", ((Map<String, Object>) steps.get(2).get("target")).get("type"));

        // Distance is present and strictly under the continuous-at-CSS ceiling
        // (durS / css * 100) — rest is excluded and warm/cool are priced easy.
        double dist = ((Number) swim.get("distance_m")).doubleValue();
        int durS = ((Number) swim.get("duration_s")).intValue();
        assertTrue(dist > 0);
        assertTrue(dist < durS / 95.0 * 100,
                "swim distance " + dist + " should be under the continuous-swim ceiling");
    }

    @Test
    @SuppressWarnings("unchecked")
    void expandWeekRunNoThresholdFallsBackToHr() {
        // No threshold_pace_run → run prescribed by HR zones; distance null.
        Map<String, Object> week = Map.of(
                "week_start", "2026-03-02", "target_hours", 6.0, "is_recovery", false, "phase", "base");
        Map<String, Object> profile = Map.of("threshold_hr", 160, "max_hr", 185);
        List<Map<String, Object>> wos = PlanTemplate.expandWeek(week, profile, null);
        Map<String, Object> run = wos.get(2);   // Run quality
        assertEquals("Run", run.get("sport"));
        assertEquals(null, run.get("distance_m"));   // no pace → no estimate
        List<Map<String, Object>> steps = (List<Map<String, Object>>) run.get("steps");
        assertEquals("hr", ((Map<String, Object>) steps.get(1).get("target")).get("type"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatorTapersAndCapsRamp() {
        // Two build weeks with a >10% jump, then something → ramp cap note.
        Map<String, Object> w1 = new java.util.LinkedHashMap<>(Map.of(
                "week_index", 1, "week_start", "2026-03-02", "phase", "build", "is_recovery", false, "target_hours", 8.0));
        Map<String, Object> w2 = new java.util.LinkedHashMap<>(Map.of(
                "week_index", 2, "week_start", "2026-03-09", "phase", "build", "is_recovery", false, "target_hours", 12.0));
        Map<String, Object> w3 = new java.util.LinkedHashMap<>(Map.of(
                "week_index", 3, "week_start", "2026-03-16", "phase", "build", "is_recovery", false, "target_hours", 10.0));
        Map<String, Object> w4 = new java.util.LinkedHashMap<>(Map.of(
                "week_index", 4, "week_start", "2026-03-23", "phase", "build", "is_recovery", false, "target_hours", 10.0));
        Map<String, Object> season = new java.util.LinkedHashMap<>();
        season.put("weeks", List.of(w1, w2, w3, w4));

        PlanValidator.Result r = PlanValidator.validateSeason(season);
        List<Map<String, Object>> weeks = (List<Map<String, Object>>) r.season().get("weeks");
        // last 2 → taper
        assertEquals("taper", weeks.get(2).get("phase"));
        assertEquals("taper", weeks.get(3).get("phase"));
        // week 2 ramp capped 8.0*1.10 = 8.8 (was 12.0)
        assertEquals(8.8, ((Number) weeks.get(1).get("target_hours")).doubleValue(), 1e-9);
        assertTrue(r.notes().stream().anyMatch(x -> x.contains("Week 2: ramp capped to 8.8h (was 12.0h, +10% max).")),
                r.notes().toString());
        assertFalse(r.notes().isEmpty());
    }

    private static final Map<String, Object> PROFILE = Map.of(
            "ftp", 250.0, "threshold_hr", 160, "max_hr", 185, "threshold_pace_run", 300.0, "css_swim", 95.0);

    private static Map<String, Object> week(double hours, String phase) {
        return Map.of("week_start", "2027-06-14", "target_hours", hours, "is_recovery", false, "phase", phase);
    }

    private static double sum(List<Map<String, Object>> rows, String key) {
        return rows.stream().mapToDouble(r -> ((Number) r.get(key)).doubleValue()).sum();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> steps(Map<String, Object> workout) {
        return (List<Map<String, Object>>) workout.get("steps");
    }

    @Test
    void nothingIsScheduledOnOrAfterRaceDay() {
        // Sunday, Saturday and Wednesday races, all inside the week of 14 June.
        for (String race : List.of("2027-06-20", "2027-06-19", "2027-06-16")) {
            LocalDate raceDate = LocalDate.parse(race);
            List<Map<String, Object>> workouts = PlanTemplate.expandWeek(week(6, "taper"), PROFILE, raceDate);
            assertFalse(workouts.isEmpty(), race);
            for (Map<String, Object> w : workouts) {
                LocalDate date = LocalDate.parse((String) w.get("date"));
                assertTrue(date.isBefore(raceDate), w.toString());
                assertTrue(((Number) w.get("duration_s")).intValue() <= 3600, w.toString());
                if (!date.isBefore(raceDate.minusDays(2))) {
                    assertTrue(((Number) w.get("duration_s")).intValue() <= 1800, w.toString());
                    assertEquals("endurance", w.get("intensity"));
                }
            }
        }
    }

    @Test
    void weekendBeforeAMondayRaceIsShort() {
        List<Map<String, Object>> workouts =
                PlanTemplate.expandWeek(week(6, "taper"), PROFILE, LocalDate.parse("2027-06-21"));
        assertEquals(6, workouts.size());
        assertTrue(((Number) workouts.get(4).get("duration_s")).intValue() <= 1800);
        assertTrue(((Number) workouts.get(5).get("duration_s")).intValue() <= 1800);
    }

    @Test
    void hardSessionsAreRepeatsWithinALimit() {
        for (String phase : List.of("base", "build")) {
            for (double hours : new double[] {4, 8, 16}) {
                for (Map<String, Object> w : PlanTemplate.expandWeek(week(hours, phase), PROFILE, null)) {
                    double hard = steps(w).stream()
                            .filter(s -> s.get("type").equals("steady"))
                            .mapToDouble(s -> ((Number) s.get("duration_s")).doubleValue()).max().orElse(0);
                    if (w.get("title").equals("Bike intervals") || w.get("title").equals("Run quality session")) {
                        long reps = steps(w).stream().filter(s -> s.get("type").equals("recovery")).count();
                        assertTrue(reps * 600 <= 3600, w.toString());
                    }
                    assertEquals(((Number) w.get("duration_s")).doubleValue(), sum(steps(w), "duration_s"), 1e-9,
                            "steps must fill the session: " + w.get("title"));
                    assertTrue(hard > 0);
                }
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void longSeasonPeaksAtTheCeilingNotDouble() {
        Map<String, Object> season = PlanTemplate.buildSeason(
                LocalDate.parse("2026-12-24"), LocalDate.parse("2027-06-20"), 8.0);
        List<Map<String, Object>> weeks =
                (List<Map<String, Object>>) PlanValidator.validateSeason(season).season().get("weeks");
        double peak = weeks.stream().mapToDouble(w -> ((Number) w.get("target_hours")).doubleValue()).max().orElseThrow();
        assertEquals(10.0, peak, 0.1);
        for (Map<String, Object> w : weeks) {
            assertEquals(((Number) w.get("target_hours")).doubleValue() * 60,
                    ((Number) w.get("target_tss")).doubleValue(), 0.5);
        }
    }

    @Test
    void aNearRaceGetsOnlyTheWeeksThatExist() {
        Map<String, Object> season = PlanTemplate.buildSeason(
                LocalDate.parse("2027-06-14"), LocalDate.parse("2027-06-20"), 8.0);
        assertEquals(1, ((List<?>) season.get("weeks")).size());
    }

    @Test
    void cappedSessionStaysConsistentAndWeekTotalsMatch() {
        List<Map<String, Object>> raw = PlanTemplate.expandWeek(week(16, "build"), PROFILE, null);
        List<Map<String, Object>> capped = PlanValidator.capWeekWorkouts(raw).workouts();
        Map<String, Object> brick = capped.get(4);
        assertEquals("Brick", brick.get("sport"));
        assertEquals((int) (4.5 * 3600), brick.get("duration_s"));
        assertEquals((int) (4.5 * 3600), sum(steps(brick), "duration_s"), 3);
        assertTrue(((Number) brick.get("planned_tss")).doubleValue()
                < ((Number) raw.get(4).get("planned_tss")).doubleValue());

        Map<String, Object> totals = new java.util.LinkedHashMap<>(week(16, "build"));
        PlanValidator.setTotals(totals, capped);
        assertEquals(sum(capped, "duration_s") / 3600, ((Number) totals.get("target_hours")).doubleValue(), 0.051);
        assertEquals(sum(capped, "planned_tss"), ((Number) totals.get("target_tss")).doubleValue(), 0.51);
    }
}
