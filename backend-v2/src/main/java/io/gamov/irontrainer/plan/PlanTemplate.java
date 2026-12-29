package io.gamov.irontrainer.plan;

import io.gamov.irontrainer.metrics.Metrics;
import io.gamov.irontrainer.util.Py;
import io.gamov.irontrainer.zones.HrZones;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Deterministic 70.3 plan structure (rules: ADR 0070, bricks: ADR 0085). Builds the season skeleton (phases, weekly volume ramp, recovery cadence) and
 * expands any week into concrete structured workouts with power/pace/HR targets
 * from the athlete's thresholds. Used as the offline fallback AND the structural
 * prior handed to the LLM. Pure; no I/O. */
public final class PlanTemplate {

    private PlanTemplate() {}

    // Fraction of weekly volume per sport.
    static final double SWIM_SPLIT = 0.20, BIKE_SPLIT = 0.50, RUN_SPLIT = 0.30;

    // Intensity multipliers vs threshold, (low, high).
    private static final Map<String, double[]> BIKE_PCT_FTP = Map.of(
            "recovery", new double[] {0.50, 0.60}, "endurance", new double[] {0.65, 0.75},
            "tempo", new double[] {0.76, 0.87}, "threshold", new double[] {0.95, 1.05},
            "vo2", new double[] {1.10, 1.20});
    private static final Map<String, double[]> RUN_PACE_FACTOR = Map.of(
            "recovery", new double[] {1.25, 1.35}, "endurance", new double[] {1.15, 1.25},
            "tempo", new double[] {1.06, 1.10}, "threshold", new double[] {0.99, 1.02},
            "vo2", new double[] {0.92, 0.96});
    private static final Map<String, double[]> SWIM_PACE_FACTOR = Map.of(
            "recovery", new double[] {1.12, 1.20}, "endurance", new double[] {1.06, 1.12},
            "tempo", new double[] {1.02, 1.05}, "threshold", new double[] {0.98, 1.02},
            "vo2", new double[] {0.94, 0.97});

    // Pool sets are swum with rest between reps, so a swim's main set is NOT one
    // continuous block — pricing the whole main-set duration as swimming
    // overstates prescribed metres (bean gy48). We reserve this fraction of the
    // main set as rest (emitted as a rest step) and exclude it from the distance
    // estimate. ~15% ≈ a typical threshold pool set (e.g. 8×100 with 15–20 s
    // rest). Tunable — a single average is fine until per-intensity data warrants
    // splitting it.
    static final double SWIM_REST_FRACTION = 0.15;

    /** Peak loading week as a multiple of the athlete's weekly-hours target. */
    static final double PEAK_FACTOR = 1.25;
    static final double MAX_WEEKLY_GROWTH = 1.06;
    static final double MIN_BASE_HOURS = 4.0;
    private static final double MIN_SESSION_H = 0.3;
    static final int BRICK_TRANSITION_S = 120;
    private static final int MIN_BRICK_BIKE_S = 1200;

    static LocalDate mondayOf(LocalDate d) {
        return d.minusDays(d.getDayOfWeek().getValue() - 1L);
    }

    /** build_season: the week-by-week skeleton from `start` to race week. */
    public static Map<String, Object> buildSeason(LocalDate start, LocalDate raceDate, double weeklyHours) {
        weeklyHours = Math.max(weeklyHours == 0.0 ? 6.0 : weeklyHours, MIN_BASE_HOURS);
        LocalDate firstMonday = mondayOf(start);
        LocalDate raceMonday = mondayOf(raceDate);
        long daysBetween = raceMonday.toEpochDay() - firstMonday.toEpochDay();
        int nWeeks = Math.max((int) (daysBetween / 7) + 1, 1);
        // Spread the climb over the whole season instead of compounding to a ceiling.
        int loadingWeeks = 0;
        for (int i = 0; i < nWeeks - 2; i++) {
            if (i % 4 != 3) {
                loadingWeeks++;
            }
        }
        double growth = loadingWeeks < 2 ? 1.0
                : Math.min(MAX_WEEKLY_GROWTH, Math.pow(PEAK_FACTOR, 1.0 / (loadingWeeks - 1)));

        List<Map<String, Object>> weeks = new ArrayList<>();
        int buildIndex = 0;
        for (int i = 0; i < nWeeks; i++) {
            LocalDate ws = firstMonday.plusWeeks(i);
            int fromEnd = nWeeks - 1 - i;
            boolean isTaper = fromEnd < 2;
            boolean isRecovery = (i % 4 == 3) && !isTaper;

            String phase;
            if (isTaper) {
                phase = "taper";
            } else if (fromEnd < 4) {
                phase = "peak";
            } else if (i < nWeeks * 0.35) {
                phase = "base";
            } else {
                phase = "build";
            }

            double hours;
            if (isTaper || isRecovery) {
                hours = weeklyHours;
            } else {
                hours = weeklyHours * Math.pow(growth, buildIndex);
                buildIndex++;
            }

            Map<String, Object> w = new LinkedHashMap<>();
            w.put("week_index", i + 1);
            w.put("week_start", ws.toString());
            w.put("phase", phase);
            w.put("is_recovery", isRecovery);
            w.put("focus", focus(phase, isRecovery));
            w.put("target_hours", Py.round(hours, 1));
            w.put("target_tss", Py.round(hours * 60, 0));   // round(_, 0) → float, like Python
            weeks.add(w);
        }

        Map<String, Object> season = new LinkedHashMap<>();
        season.put("race_name", "IRONMAN 70.3");
        season.put("race_date", raceDate.toString());
        season.put("start_date", firstMonday.toString());
        season.put("summary", nWeeks + "-week 70.3 build: base → build → peak → 2-week taper, "
                + "with recovery weeks every 4th week.");
        season.put("weeks", weeks);
        return season;
    }

    private static String focus(String phase, boolean recovery) {
        if (recovery) {
            return "Recovery week: reduced volume, keep frequency, easy intensity.";
        }
        return switch (phase) {
            case "base" -> "Aerobic base: long easy sessions, swim technique, short easy bricks.";
            case "build" -> "Add threshold work on bike/run; longer rides; bricks off the long ride.";
            case "peak" -> "Race-specific: 70.3 effort bricks at goal pace, biggest long ride, race nutrition.";
            case "taper" -> "Sharpen and freshen: cut volume, keep a short race-pace brick.";
            default -> "";
        };
    }

    // ── Week expansion ────────────────────────────────────────────────────────

    /** A (sport, dow, hours, intensity, title) template slot. */
    private record Slot(String sport, int dow, double hours, String intensity, String title) {}

    /** One skeleton week → structured daily workouts. Nothing is scheduled on or
     * after race day, and the two days before it stay short and easy. */
    public static List<Map<String, Object>> expandWeek(Map<String, Object> week, Map<String, Object> profile,
                                                       LocalDate raceDate) {
        LocalDate ws = LocalDate.parse((String) week.get("week_start"));
        Object th = week.get("target_hours");
        double hours = (th == null || ((Number) th).doubleValue() == 0.0) ? 6.0 : ((Number) th).doubleValue();
        boolean recovery = Boolean.TRUE.equals(week.get("is_recovery"));
        // A missing phase means "build"; an explicit null stays null (→ tempo).
        String phase = week.containsKey("phase") ? (String) week.get("phase") : "build";

        List<Slot> plan = isRaceWeek(ws, raceDate)
                ? raceWeek((int) (raceDate.toEpochDay() - ws.toEpochDay()), hours)
                : trainingWeek(hours, recovery, phase);

        List<Map<String, Object>> workouts = new ArrayList<>();
        for (Slot s : plan) {
            LocalDate wd = ws.plusDays(s.dow());
            Slot slot = s;
            if (raceDate != null && !isRaceWeek(ws, raceDate)) {
                long daysToRace = raceDate.toEpochDay() - wd.toEpochDay();
                if (daysToRace <= 0) {
                    continue;
                }
                if (daysToRace <= 2) {
                    // Last two days stay short and easy; a brick that close to race day becomes a spin.
                    String sport = "Brick".equals(s.sport()) ? "Bike" : s.sport();
                    slot = new Slot(sport, s.dow(), Math.min(s.hours(), 0.5), "endurance",
                            "Easy " + sport.toLowerCase(Locale.ROOT));
                }
            }
            workouts.add(workout(slot, wd, profile, phase));
        }
        return workouts;
    }

    static boolean isRaceWeek(LocalDate weekStart, LocalDate raceDate) {
        return raceDate != null && !raceDate.isBefore(weekStart) && raceDate.isBefore(weekStart.plusDays(7));
    }

    private static List<Slot> trainingWeek(double hours, boolean recovery, String phase) {
        double swimH = hours * SWIM_SPLIT, bikeH = hours * BIKE_SPLIT, runH = hours * RUN_SPLIT;
        String hard = recovery ? "endurance" : (("build".equals(phase) || "peak".equals(phase)) ? "threshold" : "tempo");
        double longRideH = bikeH * 0.70;
        double longRunH = runH * 0.65;
        List<Slot> week = new ArrayList<>();
        week.add(new Slot("Swim", 1, swimH * 0.45, "endurance", "Technique + aerobic swim"));
        week.add(new Slot("Bike", 1, bikeH * 0.30, hard, "Bike intervals"));
        week.add(new Slot("Run", 2, runH * 0.35, hard, "Run quality session"));
        week.add(new Slot("Swim", 3, swimH * 0.55, recovery ? "endurance" : "threshold", "Swim CSS set"));
        if (recovery) {
            week.add(new Slot("Bike", 5, longRideH, "endurance", "Long endurance ride"));
            week.add(new Slot("Run", 6, longRunH, "endurance", "Long run"));
            return week;
        }
        BrickSpec brick = brickSpec(phase);
        double runOffH = brick.runS() / 3600.0;
        week.add(new Slot("Brick", 5, longRideH + runOffH + BRICK_TRANSITION_S / 3600.0,
                brick.sessionIntensity(), brick.title()));
        week.add(new Slot("Run", 6, Math.max(MIN_SESSION_H, longRunH - runOffH), "endurance", "Long run"));
        return week;
    }

    /** Run-off duration and intensities for a loading or taper brick. */
    record BrickSpec(int runS, String bikeIntensity, String runIntensity, String title) {
        String sessionIntensity() {
            return "tempo".equals(bikeIntensity) || "tempo".equals(runIntensity) ? "tempo" : "endurance";
        }
    }

    static BrickSpec brickSpec(String phase) {
        return switch (phase == null ? "build" : phase) {
            case "base" -> new BrickSpec(600, "endurance", "endurance", "Easy transition brick");
            case "peak" -> new BrickSpec(1800, "tempo", "tempo", "Race-simulation brick");
            case "taper" -> new BrickSpec(900, "tempo", "tempo", "Race-pace brick");
            default -> new BrickSpec(1200, "endurance", "tempo", "Brick off the bike");
        };
    }

    /** Race week, counted back from race day. No session is longer than an hour. */
    private static List<Slot> raceWeek(int raceDow, double hours) {
        List<Slot> out = new ArrayList<>();
        addRaceSlot(out, "Swim", raceDow - 5, hours * 0.20, "endurance", "Easy swim");
        addRaceSlot(out, "Bike", raceDow - 4, hours * 0.30, "tempo", "Race-pace bike");
        addRaceSlot(out, "Run", raceDow - 3, hours * 0.20, "tempo", "Race-pace run");
        addRaceSlot(out, "Swim", raceDow - 2, Math.min(hours * 0.15, 0.5), "endurance", "Easy swim");
        addRaceSlot(out, "Bike", raceDow - 1, MIN_SESSION_H, "endurance", "Pre-race spin");
        return out;
    }

    private static void addRaceSlot(List<Slot> out, String sport, int dow, double hours,
                                    String intensity, String title) {
        if (dow >= 0) {
            out.add(new Slot(sport, dow, Math.min(hours, 1.0), intensity, title));
        }
    }

    private static Map<String, Object> workout(Slot s, LocalDate date, Map<String, Object> profile, String phase) {
        if ("Brick".equals(s.sport())) {
            return brickWorkout(s, date, profile, phase);
        }
        int durS = (int) (Math.max(s.hours(), MIN_SESSION_H) * 3600);
        List<Segment> segments = segments(s.sport(), s.intensity(), durS);
        return workoutMap(s, date, profile, durS, segments, s.sport());
    }

    /** Bike straight into run: power on the bike, pace on the run, open transition. */
    private static Map<String, Object> brickWorkout(Slot s, LocalDate date, Map<String, Object> profile, String phase) {
        BrickSpec spec = brickSpec(phase);
        int durS = (int) (Math.max(s.hours(), MIN_SESSION_H) * 3600);
        int runS = spec.runS();
        int bikeS = durS - runS - BRICK_TRANSITION_S;
        if (bikeS < MIN_BRICK_BIKE_S) {
            runS = Math.max(300, durS - BRICK_TRANSITION_S - MIN_BRICK_BIKE_S);
            bikeS = Math.max(0, durS - runS - BRICK_TRANSITION_S);
        }
        int warm = Math.min(bikeS, Math.max(300, (int) (bikeS * 0.15)));
        int bikeMain = Math.max(0, bikeS - warm);
        List<BrickSegment> parts = new ArrayList<>();
        parts.add(new BrickSegment("Bike", new Segment("warmup", warm, "endurance")));
        if (bikeMain > 0) {
            parts.add(new BrickSegment("Bike", new Segment("steady", bikeMain, spec.bikeIntensity())));
        }
        parts.add(new BrickSegment("Bike", new Segment("rest", BRICK_TRANSITION_S, null)));
        parts.add(new BrickSegment("Run", new Segment("steady", runS, spec.runIntensity())));
        int used = parts.stream().mapToInt(p -> p.segment().durationS()).sum();
        if (used < durS) {
            parts.add(new BrickSegment("Run", new Segment("cooldown", durS - used, "endurance")));
        }

        Map<String, Object> wo = new LinkedHashMap<>();
        wo.put("date", date.toString());
        wo.put("sport", "Brick");
        wo.put("title", s.title());
        wo.put("description", describeBrick(s.title(), spec, profile));
        wo.put("intensity", spec.sessionIntensity());
        wo.put("duration_s", durS);
        wo.put("distance_m", brickDistance(parts, profile));
        wo.put("planned_tss", brickTss(parts));
        List<Map<String, Object>> steps = new ArrayList<>();
        for (BrickSegment p : parts) {
            steps.add(step(p.segment().type(), p.segment().durationS(),
                    target(p.sport(), p.segment().intensity(), profile)));
        }
        wo.put("steps", steps);
        return wo;
    }

    private record BrickSegment(String sport, Segment segment) {}

    private static Map<String, Object> workoutMap(Slot s, LocalDate date, Map<String, Object> profile,
                                                 int durS, List<Segment> segments, String sport) {
        Map<String, Object> wo = new LinkedHashMap<>();
        wo.put("date", date.toString());
        wo.put("sport", s.sport());
        wo.put("title", s.title());
        wo.put("description", describe(s.title(), s.intensity(), profile));
        wo.put("intensity", s.intensity());
        wo.put("duration_s", durS);
        wo.put("distance_m", distance(sport, segments, profile));
        wo.put("planned_tss", plannedTss(sport, segments));
        List<Map<String, Object>> steps = new ArrayList<>();
        for (Segment g : segments) {
            steps.add(step(g.type(), g.durationS(), target(sport, g.intensity(), profile)));
        }
        wo.put("steps", steps);
        return wo;
    }

    private static String describeBrick(String title, BrickSpec spec, Map<String, Object> profile) {
        String bike = describe("Bike", spec.bikeIntensity(), profile);
        String run = describe("Run off the bike", spec.runIntensity(), profile);
        return title + ": bike straight into run. " + bike + " " + run;
    }

    private static double brickTss(List<BrickSegment> parts) {
        double tss = 0;
        for (BrickSegment p : parts) {
            Segment g = p.segment();
            if (g.intensity() != null) {
                tss += g.durationS() / 3600.0
                        * Math.pow(ifFor(g.intensity()), Metrics.tssExponent(p.sport())) * 100;
            }
        }
        return Py.round(tss, 1);
    }

    private static Double brickDistance(List<BrickSegment> parts, Map<String, Object> profile) {
        List<Segment> run = new ArrayList<>();
        for (BrickSegment p : parts) {
            if ("Run".equals(p.sport())) {
                run.add(p.segment());
            }
        }
        return distance("Run", run, profile);
    }

    private static String describe(String title, String intensity, Map<String, Object> profile) {
        String zone = HrZones.zoneLabel(intensity);
        int[] hr = HrZones.hrRangeForIntensity(intensity, intFromProfile(profile, "threshold_hr"),
                intFromProfile(profile, "max_hr"));
        if (zone != null && hr != null) {
            return String.format("%s: %s (%s · HR %d–%d bpm).", title, intensity, zone, hr[0], hr[1]);
        }
        if (zone != null) {
            return String.format("%s: %s (%s).", title, intensity, zone);
        }
        return String.format("%s: %s.", title, intensity);
    }

    private static double ifFor(String intensity) {
        return switch (intensity) {
            case "recovery" -> 0.55;
            case "endurance" -> 0.70;
            case "tempo" -> 0.85;
            case "threshold" -> 0.98;
            case "vo2" -> 1.10;
            default -> 0.70;
        };
    }

    /** One step before targets are attached; null intensity = rest. */
    private record Segment(String type, int durationS, String intensity) {}

    /** Repeats for one hard intensity: rep and recovery length, and the most
     * time at that intensity one session may hold. */
    private record Repeats(int workS, int recoverS, int maxWorkS) {}

    private static Repeats repeats(String sport, String intensity) {
        boolean bike = "Bike".equals(sport);
        return switch (intensity) {
            case "tempo" -> bike ? new Repeats(900, 300, 3600) : new Repeats(600, 120, 2400);
            case "threshold" -> bike ? new Repeats(600, 300, 2400) : new Repeats(480, 120, 1920);
            default -> null;
        };
    }

    private static List<Segment> segments(String sport, String intensity, int durS) {
        int warm = (int) (durS * 0.15);
        int cool = (int) (durS * 0.10);
        int main = durS - warm - cool;
        List<Segment> out = new ArrayList<>();
        out.add(new Segment("warmup", warm, "endurance"));

        Repeats r = "Swim".equals(sport) ? null : repeats(sport, intensity);
        if (r != null) {
            int n = Math.min(main / (r.workS() + r.recoverS()), r.maxWorkS() / r.workS());
            int left = main;
            if (n == 0) {
                int work = Math.min(main, r.workS());
                out.add(new Segment("steady", work, intensity));
                left -= work;
            }
            for (int i = 0; i < n; i++) {
                out.add(new Segment("steady", r.workS(), intensity));
                out.add(new Segment("recovery", r.recoverS(), "recovery"));
                left -= r.workS() + r.recoverS();
            }
            if (left >= 300) {
                out.add(new Segment("steady", left, "endurance"));
            } else {
                cool += left;
            }
        } else {
            // A 0-second rest step would export as an open (never-ending) FIT step.
            int rest = "Swim".equals(sport) ? (int) (main * SWIM_REST_FRACTION) : 0;
            out.add(new Segment("steady", main - rest, intensity));
            if (rest > 0) {
                out.add(new Segment("rest", rest, null));
            }
        }
        out.add(new Segment("cooldown", cool, "endurance"));
        return out;
    }

    private static Map<String, Object> target(String sport, String intensity, Map<String, Object> profile) {
        if (intensity == null) {
            return openTarget();
        }
        if ("Swim".equals(sport)) {
            return rangeTarget("pace", SWIM_PACE_FACTOR.get(intensity), dblFromProfile(profile, "css_swim"), "sec_per_100m");
        }
        boolean bike = "Bike".equals(sport);
        Double base = dblFromProfile(profile, bike ? "ftp" : "threshold_pace_run");
        if (base == null || base == 0.0) {
            return hrTarget(intensity, profile);
        }
        return bike ? rangeTarget("power", BIKE_PCT_FTP.get(intensity), base, "W")
                : rangeTarget("pace", RUN_PACE_FACTOR.get(intensity), base, "sec_per_km");
    }

    /** Load of the steps as prescribed, so easy minutes are not billed as hard. */
    private static double plannedTss(String sport, List<Segment> segments) {
        double tss = 0;
        for (Segment g : segments) {
            if (g.intensity() != null) {
                tss += g.durationS() / 3600.0
                        * Math.pow(ifFor(g.intensity()), Metrics.tssExponent(sport)) * 100;
            }
        }
        return Py.round(tss, 1);
    }

    /** Metres covered by the steps at target pace, rest excluded; null without a
     * threshold pace, and for the bike. */
    private static Double distance(String sport, List<Segment> segments, Map<String, Object> profile) {
        if ("Bike".equals(sport)) {
            return null;
        }
        boolean swim = "Swim".equals(sport);
        Double base = dblFromProfile(profile, swim ? "css_swim" : "threshold_pace_run");
        if (base == null || base == 0.0) {
            return null;
        }
        double metres = 0;
        for (Segment g : segments) {
            if (g.intensity() != null) {
                double pace = base * mid((swim ? SWIM_PACE_FACTOR : RUN_PACE_FACTOR).get(g.intensity()));
                metres += g.durationS() / pace * (swim ? 100 : 1000);
            }
        }
        return (double) Py.roundInt(metres);
    }

    private static Map<String, Object> step(String type, int durationS, Map<String, Object> target) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", type);
        s.put("duration_s", durationS);
        s.put("target", target);
        return s;
    }

    private static Map<String, Object> hrTarget(String intensity, Map<String, Object> profile) {
        int[] hr = HrZones.hrRangeForIntensity(intensity, intFromProfile(profile, "threshold_hr"),
                intFromProfile(profile, "max_hr"));
        if (hr == null) {
            return openTarget();
        }
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("type", "hr");
        t.put("unit", "bpm");
        t.put("low", hr[0]);
        t.put("high", hr[1]);
        return t;
    }

    private static Map<String, Object> rangeTarget(String kind, double[] factors, Double base, String unit) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("type", kind);
        t.put("unit", unit);
        if (base == null) {
            t.put("low", null);
            t.put("high", null);
            return t;
        }
        if ("W".equals(unit)) {
            t.put("low", Py.roundInt(base * factors[0]));
            t.put("high", Py.roundInt(base * factors[1]));
            return t;
        }
        long lo = Py.roundInt(base * factors[0]);
        long hi = Py.roundInt(base * factors[1]);
        t.put("low", Math.min(lo, hi));
        t.put("high", Math.max(lo, hi));
        return t;
    }

    private static double mid(double[] f) {
        return (f[0] + f[1]) / 2;
    }

    /** An "open" target (no pace/HR/power band) — used for rest intervals. */
    private static Map<String, Object> openTarget() {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("type", "open");
        t.put("unit", "");
        t.put("low", null);
        t.put("high", null);
        return t;
    }

    private static Double dblFromProfile(Map<String, Object> profile, String key) {
        Object v = profile.get(key);
        return v == null ? null : ((Number) v).doubleValue();
    }

    private static Integer intFromProfile(Map<String, Object> profile, String key) {
        Object v = profile.get(key);
        return v == null ? null : ((Number) v).intValue();
    }
}
