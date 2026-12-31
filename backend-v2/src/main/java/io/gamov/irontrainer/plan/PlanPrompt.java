package io.gamov.irontrainer.plan;

import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.tests.FitnessTestResult;
import io.gamov.irontrainer.util.PyJson;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Only manual inputs and fresh calendar rules cross the model boundary (ADR 0091). */
record PlanPrompt(Map<String, Object> goals, double hours) {
    static PlanPrompt from(Athlete a, LocalDate raceDate) {
        Map<String, Object> goals = new LinkedHashMap<>();
        goals.put("race_date", raceDate.toString());
        double hours = 6.0;
        if (a != null) {
            if (a.manualWeeklyHours != null && a.manualWeeklyHours.equals(a.weeklyHoursTarget)
                    && a.manualWeeklyHours > 0) {
                hours = a.manualWeeklyHours;
                goals.put("weekly_hours_target", hours);
            }
            // The profile can be seeded by sync. Copy only matching values from manual tests.
            List<FitnessTestResult> tests = FitnessTestResult.list(
                    "athleteId = ?1 and applied = true and manualEntry = true", a.id);
            for (FitnessTestResult test : tests) {
                Map<String, Object> result = test.parsedResult();
                add(goals, result, "ftp", a.ftp);
                add(goals, result, "threshold_hr", a.thresholdHr);
                add(goals, result, "threshold_pace_run", a.thresholdPaceRun);
                add(goals, result, "css_swim", a.cssSwim);
            }
        }
        return new PlanPrompt(goals, hours);
    }

    private static void add(Map<String, Object> goals, Map<String, Object> result, String key, Number current) {
        if (current != null && result.get(key) instanceof Number value && value.doubleValue() == current.doubleValue()) {
            goals.put(key, value);
        }
    }

    String season(LocalDate start, LocalDate race) {
        return PyJson.dumps(weeks(start, race));
    }

    String week(LocalDate start, LocalDate race, String weekStart) {
        // Stored weeks may contain legacy model text and totals based on inferred availability.
        return PyJson.dumps(weeks(start, race).stream().filter(w -> weekStart.equals(w.get("week_start")))
                .findFirst().orElseThrow(() -> new PlanLlm.Unavailable("Week outside race calendar.")));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> weeks(LocalDate start, LocalDate race) {
        var template = PlanTemplate.buildSeason(start, race, hours);
        var weeks = (List<Map<String, Object>>) template.get("weeks");
        return weeks.stream().map(w -> Map.of("week_start", w.get("week_start"), "week_index", w.get("week_index"),
                "phase", w.get("phase"), "is_recovery", w.get("is_recovery"), "target_hours", w.get("target_hours")))
                .toList();
    }
}
