package io.gamov.irontrainer.dashboards;

import io.gamov.irontrainer.util.PyJson;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleUnaryOperator;

/** The session average a workout's steps add up to, as a range: every step at the
 * low end of its target up to every step at the high end.
 *
 * @param warmupEnd the hard end of the warm-up target, null without a warm-up. An
 * average no harder than this also fits a session that was easy throughout. */
record PlannedRange(double low, double high, int durationS, Double warmupEnd) {

    private static final Set<String> PACE_UNITS = Set.of("sec_per_km", "sec/km");
    private static final Set<String> POWER_UNITS = Set.of("W", "watts");

    /** Average pace in sec/km, so {@code low} is the fast end. Null unless every step has a pace target. */
    static PlannedRange pace(String structureJson) {
        // Average pace is time over distance: the time-weighted harmonic mean of the step paces.
        return of(structureJson, "pace", PACE_UNITS, p -> 1 / p, m -> 1 / m);
    }

    /** Average power in watts. Null unless every step has a power target. */
    static PlannedRange averagePower(String structureJson) {
        return of(structureJson, "power", POWER_UNITS, p -> p, m -> m);
    }

    /** Weighted power in watts, which counts hard minutes to the fourth power. */
    static PlannedRange weightedPower(String structureJson) {
        return of(structureJson, "power", POWER_UNITS, p -> Math.pow(p, 4), m -> Math.pow(m, 0.25));
    }

    private static PlannedRange of(String structureJson, String type, Set<String> units,
                                   DoubleUnaryOperator weigh, DoubleUnaryOperator unweigh) {
        if (!(parse(structureJson) instanceof List<?> steps) || steps.isEmpty()) {
            return null;
        }
        double low = 0;
        double high = 0;
        double seconds = 0;
        Double warmupEnd = null;
        for (Object o : steps) {
            if (!(o instanceof Map<?, ?> step) || !(step.get("target") instanceof Map<?, ?> target)
                    || !type.equals(target.get("type")) || !(target.get("unit") instanceof String unit)
                    || !units.contains(unit)) {
                return null;
            }
            double duration = positive(step.get("duration_s"));
            double a = positive(target.get("low"));
            double b = positive(target.get("high"));
            if (duration == 0 || a == 0 || b == 0) {
                return null;
            }
            low += duration * weigh.applyAsDouble(Math.min(a, b));
            high += duration * weigh.applyAsDouble(Math.max(a, b));
            seconds += duration;
            if ("warmup".equals(step.get("type"))) {
                warmupEnd = "pace".equals(type) ? Math.min(a, b) : Math.max(a, b);
            }
        }
        return new PlannedRange(unweigh.applyAsDouble(low / seconds),
                unweigh.applyAsDouble(high / seconds), (int) seconds, warmupEnd);
    }

    /** Null for unreadable JSON: callers report the session as not comparable. */
    private static Object parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return PyJson.loads(json);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static double positive(Object o) {
        return o instanceof Number n && n.doubleValue() > 0 ? n.doubleValue() : 0;
    }
}
