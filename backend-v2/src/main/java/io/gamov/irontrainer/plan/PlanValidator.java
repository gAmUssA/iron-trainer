package io.gamov.irontrainer.plan;

import io.gamov.irontrainer.util.Py;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deterministic safety validator (rules: ADR 0070).
 * Clamps unsafe ramps, enforces recovery cadence + a 2-week taper, caps volume
 * at a multiple of the athlete's own target, and returns the corrected season plus human-readable adjustments. The
 * adjustment strings are byte-parity (they surface as the response `adjustments`).
 * Pure; no I/O. */
public final class PlanValidator {

    private PlanValidator() {}

    private static final double MAX_WEEKLY_RAMP = 1.10;
    private static final int RECOVERY_EVERY = 4;
    private static final double RECOVERY_FACTOR = 0.65;
    private static final double MIN_WEEK_HOURS = 2.0;
    private static final double ABS_MAX_WEEK_HOURS = 16.0;
    private static final int TAPER_WEEKS = 2;

    private static final Map<String, Double> SESSION_CAPS_H = Map.of(
            "Bike", 4.0, "Run", 2.5, "Swim", 1.5, "Brick", 4.5);

    public record Result(Map<String, Object> season, List<String> notes) {}

    @SuppressWarnings("unchecked")
    public static Result validateSeason(Map<String, Object> season) {
        List<Map<String, Object>> src = (List<Map<String, Object>>) season.getOrDefault("weeks", List.of());
        List<Map<String, Object>> weeks = new ArrayList<>();
        for (Map<String, Object> w : src) {
            weeks.add(new LinkedHashMap<>(w));   // [dict(w) for w in weeks]
        }
        List<String> notes = new ArrayList<>();
        int n = weeks.size();
        if (n == 0) {
            return new Result(season, new ArrayList<>(List.of("No weeks in plan.")));
        }

        // 1) Taper: force the last TAPER_WEEKS into taper.
        for (Map<String, Object> w : weeks) {
            w.put("phase", w.getOrDefault("phase", "build"));
        }
        for (int offset = 1; offset <= TAPER_WEEKS; offset++) {
            int idx = n - offset;
            if (idx >= 0) {
                weeks.get(idx).put("phase", "taper");
            }
        }

        // 2) Recovery cadence before the taper.
        int buildStreak = 0;
        int lastTaperStart = n - TAPER_WEEKS;
        for (int i = 0; i < lastTaperStart; i++) {
            if (truthy(weeks.get(i).get("is_recovery"))) {
                buildStreak = 0;
                continue;
            }
            buildStreak++;
            if (buildStreak >= RECOVERY_EVERY) {
                weeks.get(i).put("is_recovery", true);
                notes.add("Week " + (i + 1) + ": inserted recovery week (≥" + RECOVERY_EVERY
                        + " hard weeks in a row).");
                buildStreak = 0;
            }
        }

        double ceiling = ABS_MAX_WEEK_HOURS;
        if (season.get("base_weekly_hours") instanceof Number base && base.doubleValue() > 0) {
            ceiling = Math.min(ceiling, PlanTemplate.PEAK_FACTOR
                    * Math.max(base.doubleValue(), PlanTemplate.MIN_BASE_HOURS));
        }

        // 3) Ramp cap + recovery/taper scaling + absolute bounds.
        Double prevBuildHours = null;
        for (int i = 0; i < n; i++) {
            Map<String, Object> w = weeks.get(i);
            double hours = w.get("target_hours") == null ? 0.0 : ((Number) w.get("target_hours")).doubleValue();
            boolean isTaper = "taper".equals(w.get("phase"));
            boolean isRecovery = truthy(w.get("is_recovery"));

            if (isTaper) {
                double base = prevBuildHours != null ? prevBuildHours : hours;
                int taperPos = i - lastTaperStart;
                double factor = taperPos == 0 ? 0.6 : 0.4;
                double target = base * factor;
                if (Math.abs(hours - target) > 0.1) {
                    notes.add("Week " + (i + 1) + ": taper set to " + Py.f1(target) + "h (was "
                            + Py.f1(hours) + "h).");
                }
                hours = target;
            } else if (isRecovery) {
                double base = prevBuildHours != null ? prevBuildHours : hours;
                double target = base * RECOVERY_FACTOR;
                if (hours > target + 0.1) {
                    notes.add("Week " + (i + 1) + ": recovery reduced to " + Py.f1(target) + "h (was "
                            + Py.f1(hours) + "h).");
                    hours = target;
                }
            } else {
                if (prevBuildHours != null && hours > prevBuildHours * MAX_WEEKLY_RAMP) {
                    double capped = prevBuildHours * MAX_WEEKLY_RAMP;
                    notes.add("Week " + (i + 1) + ": ramp capped to " + Py.f1(capped) + "h (was "
                            + Py.f1(hours) + "h, +10% max).");
                    hours = capped;
                }
            }

            if (hours > ceiling + 0.05) {
                notes.add("Week " + (i + 1) + ": clamped to " + Py.f1(ceiling) + "h ceiling.");
                hours = ceiling;
            }
            if (hours < MIN_WEEK_HOURS) {
                hours = MIN_WEEK_HOURS;
            }

            double rounded = Py.round(hours, 1);
            w.put("target_hours", rounded);
            w.put("target_tss", Py.round(rounded * 60, 0));
            if (!isTaper && !isRecovery) {
                prevBuildHours = rounded;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>(season);
        out.put("weeks", weeks);
        return new Result(out, notes);
    }

    public record WeekResult(List<Map<String, Object>> workouts, List<String> notes) {}

    /** validate_week_workouts: cap individual session durations, returning the
     * capped workouts + cap notes (replan-week surfaces them; generate discards
     * them). The consecutive-hard-day loop is informational and adds no notes. */
    public static WeekResult capWeekWorkouts(List<Map<String, Object>> workouts) {
        List<Map<String, Object>> fixed = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (Map<String, Object> w : workouts) {
            Map<String, Object> c = new LinkedHashMap<>(w);
            double capH = SESSION_CAPS_H.getOrDefault(String.valueOf(c.getOrDefault("sport", "")), 4.0);
            double dur = c.get("duration_s") == null ? 0.0 : ((Number) c.get("duration_s")).doubleValue();
            if (dur > capH * 3600) {
                notes.add(c.get("date") + " " + c.get("sport") + ": capped to " + capH
                        + "h (was " + Py.f1(dur / 3600) + "h).");
                scale(c, capH * 3600 / dur);
            }
            fixed.add(c);
        }
        return new WeekResult(fixed, notes);
    }

    /** Shorten a workout as a whole: duration, steps, load and distance together. */
    @SuppressWarnings("unchecked")
    private static void scale(Map<String, Object> w, double factor) {
        w.put("duration_s", (int) Math.round(((Number) w.get("duration_s")).doubleValue() * factor));
        if (w.get("planned_tss") instanceof Number tss) {
            w.put("planned_tss", Py.round(tss.doubleValue() * factor, 1));
        }
        if (w.get("distance_m") instanceof Number m) {
            w.put("distance_m", (double) Py.roundInt(m.doubleValue() * factor));
        }
        if (w.get("steps") instanceof List<?> steps) {
            List<Map<String, Object>> scaled = new ArrayList<>();
            for (Object o : steps) {
                Map<String, Object> step = new LinkedHashMap<>((Map<String, Object>) o);
                if (step.get("duration_s") instanceof Number d && d.doubleValue() > 0) {
                    step.put("duration_s", Math.max(1, (int) Math.round(d.doubleValue() * factor)));
                }
                scaled.add(step);
            }
            w.put("steps", scaled);
        }
    }

    /** Make the week's totals state what its sessions add up to. */
    static void setTotals(Map<String, Object> week, List<Map<String, Object>> workouts) {
        double seconds = 0;
        double tss = 0;
        for (Map<String, Object> w : workouts) {
            seconds += w.get("duration_s") instanceof Number d ? d.doubleValue() : 0;
            tss += w.get("planned_tss") instanceof Number t ? t.doubleValue() : 0;
        }
        week.put("target_hours", Py.round(seconds / 3600, 1));
        week.put("target_tss", Py.round(tss, 0));
    }

    /** Loading weeks need a brick; recovery weeks and the last two days do not. */
    static boolean brickRulesHold(List<Map<String, Object>> workouts, Map<String, Object> week,
                                  LocalDate raceDate) {
        boolean recovery = truthy(week.get("is_recovery"));
        String phase = week.get("phase") instanceof String p ? p : "build";
        LocalDate weekStart = week.get("week_start") instanceof String ws ? LocalDate.parse(ws) : null;
        boolean raceWeek = PlanTemplate.isRaceWeek(weekStart, raceDate);
        boolean hasBrick = false;
        for (Map<String, Object> w : workouts) {
            if (!"Brick".equals(String.valueOf(w.get("sport")))) {
                continue;
            }
            if (hasBrick || recovery || raceWeek || !hasBrickLegs(w)) return false;
            hasBrick = true;
            if (!(w.get("date") instanceof String date)) return false;
            LocalDate day;
            try {
                day = LocalDate.parse(date);
            } catch (java.time.format.DateTimeParseException invalid) {
                return false;
            }
            if (day.isBefore(weekStart) || !day.isBefore(weekStart.plusDays(7))
                    || raceDate != null && !day.isBefore(raceDate.minusDays(2))) return false;
        }
        if (recovery || raceWeek || "taper".equals(phase)) {
            return true;
        }
        return hasBrick;
    }

    private static boolean hasBrickLegs(Map<String, Object> workout) {
        if (!(workout.get("steps") instanceof List<?> steps)
                || !(workout.get("duration_s") instanceof Number duration)) return false;
        boolean bike = false;
        boolean transition = false;
        boolean run = false;
        long seconds = 0;
        for (Object item : steps) {
            if (!(item instanceof Map<?, ?> step) || !(step.get("duration_s") instanceof Number length)
                    || length.intValue() <= 0 || !(step.get("target") instanceof Map<?, ?> target)) return false;
            seconds += length.intValue();
            Object type = target.get("type");
            if ("open".equals(type)) {
                if (!bike || transition) return false;
                transition = true;
            } else if (!transition && ("power".equals(type) || "hr".equals(type))) {
                bike = true;
            } else if (transition && ("pace".equals(type) || "hr".equals(type))) {
                run = true;
            } else {
                return false;
            }
        }
        return run && seconds == duration.longValue();
    }

    private static boolean truthy(Object v) {
        return v instanceof Boolean b && b;
    }
}
