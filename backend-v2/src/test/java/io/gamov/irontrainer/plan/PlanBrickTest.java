package io.gamov.irontrainer.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.service.SystemMessage;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bricks as first-class sessions: template progression, taper, validator, prompt. */
class PlanBrickTest {

    private static final Map<String, Object> PROFILE = Map.of(
            "ftp", 250.0, "threshold_hr", 160, "max_hr", 185, "threshold_pace_run", 300.0, "css_swim", 95.0);

    private static Map<String, Object> week(String start, String phase, boolean recovery) {
        return Map.of("week_start", start, "target_hours", 8.0, "is_recovery", recovery, "phase", phase);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> steps(Map<String, Object> workout) {
        return (List<Map<String, Object>>) workout.get("steps");
    }

    private static Map<String, Object> brick(List<Map<String, Object>> workouts) {
        return workouts.stream().filter(w -> "Brick".equals(w.get("sport"))).findFirst().orElseThrow();
    }

    private static int runOffSeconds(Map<String, Object> workout) {
        return steps(workout).stream()
                .filter(s -> {
                    Object t = s.get("target");
                    return t instanceof Map<?, ?> m && "pace".equals(m.get("type"));
                })
                .mapToInt(s -> ((Number) s.get("duration_s")).intValue())
                .sum();
    }

    @Test
    void loadingWeeksTurnTheLongRideIntoABrickThatGetsLongerTowardRacePace() {
        Map<String, Object> base = brick(PlanTemplate.expandWeek(week("2026-03-02", "base", false), PROFILE, null));
        Map<String, Object> build = brick(PlanTemplate.expandWeek(week("2026-04-06", "build", false), PROFILE, null));
        Map<String, Object> peak = brick(PlanTemplate.expandWeek(week("2026-05-04", "peak", false), PROFILE, null));

        assertEquals("Easy transition brick", base.get("title"));
        assertEquals("Brick off the bike", build.get("title"));
        assertEquals("Race-simulation brick", peak.get("title"));
        assertTrue(runOffSeconds(base) < runOffSeconds(build));
        assertTrue(runOffSeconds(build) < runOffSeconds(peak));
        assertEquals("tempo", peak.get("intensity"));
        assertTrue(((String) peak.get("description")).contains("bike straight into run"));
        assertTrue(steps(peak).stream().anyMatch(s -> "rest".equals(s.get("type"))));
        assertEquals("power", ((Map<?, ?>) steps(peak).get(0).get("target")).get("type"));
        assertTrue(steps(peak).stream().anyMatch(s -> {
            Object t = s.get("target");
            return t instanceof Map<?, ?> m && "pace".equals(m.get("type"));
        }));
        assertEquals(((Number) peak.get("duration_s")).doubleValue(),
                steps(peak).stream().mapToDouble(s -> ((Number) s.get("duration_s")).doubleValue()).sum(), 1e-9);
    }

    @Test
    void recoveryAndRaceWeeksHaveNoBrick() {
        List<Map<String, Object>> recovery =
                PlanTemplate.expandWeek(week("2026-03-23", "build", true), PROFILE, null);
        assertTrue(recovery.stream().noneMatch(w -> "Brick".equals(w.get("sport"))));
        assertTrue(recovery.stream().anyMatch(w -> "Bike".equals(w.get("sport"))
                && "Long endurance ride".equals(w.get("title"))));

        List<Map<String, Object>> raceWeek = PlanTemplate.expandWeek(
                week("2027-06-14", "taper", false), PROFILE, LocalDate.parse("2027-06-20"));
        assertTrue(raceWeek.stream().noneMatch(w -> "Brick".equals(w.get("sport"))));
    }

    @Test
    void taperKeepsAShortRacePaceBrickUntilTheLastTwoDays() {
        List<Map<String, Object>> taper = PlanTemplate.expandWeek(
                week("2027-06-07", "taper", false), PROFILE, LocalDate.parse("2027-06-20"));
        Map<String, Object> brick = brick(taper);
        assertEquals("Race-pace brick", brick.get("title"));
        assertEquals("tempo", brick.get("intensity"));
        assertTrue(runOffSeconds(brick) <= 900);

        List<Map<String, Object>> beforeMonday = PlanTemplate.expandWeek(
                week("2027-06-14", "taper", false), PROFILE, LocalDate.parse("2027-06-21"));
        assertTrue(beforeMonday.stream().noneMatch(w -> "Brick".equals(w.get("sport"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void seasonPlanPlacesBricksOnLoadingWeeksOnly() {
        Map<String, Object> season = PlanValidator.validateSeason(PlanTemplate.buildSeason(
                LocalDate.parse("2026-12-24"), LocalDate.parse("2027-06-20"), 8.0)).season();
        List<Map<String, Object>> weeks = (List<Map<String, Object>>) season.get("weeks");
        LocalDate race = LocalDate.parse("2027-06-20");
        int bricks = 0;
        for (Map<String, Object> w : weeks) {
            List<Map<String, Object>> workouts = PlanTemplate.expandWeek(w, PROFILE, race);
            boolean recovery = Boolean.TRUE.equals(w.get("is_recovery"));
            boolean raceWeek = PlanTemplate.isRaceWeek(LocalDate.parse((String) w.get("week_start")), race);
            long n = workouts.stream().filter(x -> "Brick".equals(x.get("sport"))).count();
            if (recovery || raceWeek) {
                assertEquals(0, n, w.toString());
            } else if (!"taper".equals(w.get("phase"))) {
                assertEquals(1, n, w.toString());
                bricks++;
            }
            assertTrue(PlanValidator.brickRulesHold(workouts, w, race), w.toString());
        }
        assertTrue(bricks >= 8, "loading weeks should carry bricks, got " + bricks);
    }

    @Test
    void llmWeeksThatSkipOrMisplaceABrickFailTheRules() {
        Map<String, Object> build = week("2026-04-06", "build", false);
        List<Map<String, Object>> noBrick = List.of(Map.of("date", "2026-04-11", "sport", "Bike"));
        assertFalse(PlanValidator.brickRulesHold(noBrick, build, LocalDate.parse("2027-06-20")));

        List<Map<String, Object>> withBrick = PlanTemplate.expandWeek(build, PROFILE, null);
        assertTrue(PlanValidator.brickRulesHold(withBrick, build, LocalDate.parse("2027-06-20")));

        Map<String, Object> recovery = week("2026-03-23", "build", true);
        assertFalse(PlanValidator.brickRulesHold(withBrick, recovery, LocalDate.parse("2027-06-20")));
    }

    @Test
    void rejectEmptyDuplicateOrUndatedBricks() {
        var week = week("2026-04-06", "build", false);
        var session = brick(PlanTemplate.expandWeek(week, PROFILE, null));
        assertFalse(PlanValidator.brickRulesHold(List.of(session, session), week, null));
        var invalid = new java.util.LinkedHashMap<>(session);
        invalid.put("steps", List.of());
        assertFalse(PlanValidator.brickRulesHold(List.of(invalid), week, null));
        invalid.put("steps", steps(session).reversed());
        assertFalse(PlanValidator.brickRulesHold(List.of(invalid), week, null));
        invalid.put("steps", steps(session));
        for (String date : List.of("invalid", "2026-04-05", "2026-04-13")) {
            invalid.put("date", date);
            assertFalse(PlanValidator.brickRulesHold(List.of(invalid), week, null));
        }
    }

    @Test
    void weekPromptRequiresBrickProgressionToRacePace() throws Exception {
        var method = PlanAi.class.getMethod("generateWeek", String.class, String.class, String.class);
        String prompt = String.join("\n", method.getAnnotation(SystemMessage.class).value());
        assertTrue(prompt.contains("bike straight into run"), prompt);
        assertTrue(prompt.contains("race-simulation brick"), prompt);
        assertTrue(prompt.contains("goal pace"), prompt);
        assertTrue(prompt.contains("recovery week"), prompt);
    }
}
