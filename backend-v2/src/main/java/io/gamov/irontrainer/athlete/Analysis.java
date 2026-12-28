package io.gamov.irontrainer.athlete;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.metrics.Metrics;
import io.gamov.irontrainer.metrics.MetricsWrite;
import io.gamov.irontrainer.util.Iso;
import io.gamov.irontrainer.util.Py;
import io.gamov.irontrainer.util.PyJson;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Infer athlete thresholds from recent Strava summary history — faithful port of
 * app/analysis.py (infer_profile) + services.seed_profile_if_empty. Deliberately
 * simple heuristics that SEED an empty profile; every value is surfaced for the
 * athlete to confirm. JSON must match FastAPI: round(x,0)/round(x,1) → Py.round
 * (float), round()/int() → integer, `:.0f`/`:.1f` → Py.f0/Py.f1. */
public final class Analysis {

    private Analysis() {}

    static final int THRESHOLD_WINDOW_DAYS = 84;
    static final int AVAILABILITY_WINDOW_DAYS = 56;

    /** infer_profile with the default 84d threshold / 56d availability windows. */
    public static Map<String, Object> inferProfile(List<Activity> activities, LocalDate today) {
        return inferProfile(activities, today, THRESHOLD_WINDOW_DAYS, AVAILABILITY_WINDOW_DAYS);
    }

    public static Map<String, Object> inferProfile(List<Activity> activities, LocalDate today,
            int thresholdWindowDays, int availabilityWindowDays) {
        LocalDate thCutoff = today.minusDays(thresholdWindowDays);
        LocalDate avCutoff = today.minusDays(availabilityWindowDays);

        double bestNp = 0.0;                 // the ride behind the best FTP estimate
        double bestFtp = 0.0;
        Double fastestRunPace = null;        // sec/km (smaller is faster)
        Double thresholdRun = null;
        Double fastestSwimPace = null;       // sec/100m
        int bestThresholdHr = 0;
        int observedMaxHr = 0;
        double availabilitySeconds = 0.0;

        for (Activity a : activities) {
            LocalDate day = Iso.parseDate(a.startDate);   // fromisoformat(...).date(), null on bad
            if (day == null) continue;       // Python: KeyError/ValueError → skip
            String sport = a.sport;
            double moving = a.movingTime == null ? 0 : a.movingTime;   // moving_time or 0
            double distance = a.distance == null ? 0 : a.distance;     // distance or 0
            Double avgHr = a.avgHr;
            Double maxHr = a.maxHr;

            if (maxHr != null && maxHr != 0.0) {                       // if max_hr:
                observedMaxHr = Math.max(observedMaxHr, (int) maxHr.doubleValue());
            }
            if (!day.isBefore(avCutoff)) availabilitySeconds += moving;  // day >= av_cutoff
            if (day.isBefore(thCutoff)) continue;                        // day < th_cutoff

            boolean sustained = moving >= 1200;                          // >= 20 min

            if ("Bike".equals(sport) && sustained) {
                Double np = (a.weightedPower != null && a.weightedPower != 0.0)
                        ? a.weightedPower : a.avgPower;                  // weighted_power or avg_power
                if (np != null && np != 0.0 && Metrics.measuredPower(a.hasPowerMeter)) {
                    double estimate = np * hourFactor(moving, 0.95);
                    if (estimate > bestFtp) {
                        bestFtp = estimate;
                        bestNp = np;
                    }
                }
                if (avgHr != null && avgHr != 0.0) {
                    bestThresholdHr = Math.max(bestThresholdHr, (int) avgHr.doubleValue());
                }
            }
            if ("Run".equals(sport) && sustained && distance > 0) {
                double pace = moving / (distance / 1000.0);             // sec/km
                double estimate = pace * hourFactor(moving, 1.04);
                if (thresholdRun == null || estimate < thresholdRun) {
                    thresholdRun = estimate;
                    fastestRunPace = pace;
                }
                if (avgHr != null && avgHr != 0.0) {
                    bestThresholdHr = Math.max(bestThresholdHr, (int) avgHr.doubleValue());
                }
            }
            if ("Swim".equals(sport) && distance >= 400) {
                double pace = moving / (distance / 100.0);              // sec/100m
                if (fastestSwimPace == null || pace < fastestSwimPace) fastestSwimPace = pace;
            }
        }

        Map<String, Object> basis = new LinkedHashMap<>();
        Map<String, Object> out = new LinkedHashMap<>();
        // InferredProfile.as_dict() field order: ftp, threshold_hr, max_hr,
        // threshold_pace_run, css_swim, weekly_hours_target, basis.
        Object ftp = null, thresholdHr = null, maxHr = null,
                thresholdPaceRun = null, cssSwim = null, weeklyHoursTarget = null;

        if (bestNp > 0) {
            ftp = Py.round(bestFtp, 0);
            basis.put("ftp", Py.f0(bestFtp / bestNp * 100) + "% of a sustained ride at "
                    + Py.f0(bestNp) + "W in the last 12 weeks");
        }
        if (fastestRunPace != null && fastestRunPace != 0.0) {
            thresholdPaceRun = Py.round(thresholdRun, 0);
            basis.put("threshold_pace_run", "sustained run at " + fmtPaceKm(fastestRunPace)
                    + ", adjusted to one-hour pace");
        }
        if (fastestSwimPace != null && fastestSwimPace != 0.0) {
            cssSwim = Py.round(fastestSwimPace, 0);
            basis.put("css_swim", "fastest sustained swim pace (" + fmtPace100(fastestSwimPace) + ")");
        }
        if (bestThresholdHr > 0) {
            thresholdHr = (long) bestThresholdHr;
            basis.put("threshold_hr", "max avg HR on sustained efforts (" + bestThresholdHr + " bpm)");
        } else if (observedMaxHr > 0) {
            thresholdHr = Py.roundInt(observedMaxHr * 0.92);
            basis.put("threshold_hr", "~92% of observed max HR (" + observedMaxHr + " bpm)");
        }
        if (observedMaxHr > 0) {
            maxHr = (long) observedMaxHr;
        }
        double weeks = availabilityWindowDays / 7.0;
        double hours = availabilitySeconds / 3600.0;
        if (hours > 0) {
            weeklyHoursTarget = Py.round(hours / weeks, 1);
            basis.put("weekly_hours_target", "avg of " + Py.f1(hours)
                    + "h over last " + (int) weeks + " weeks");
        }

        out.put("ftp", ftp);
        out.put("threshold_hr", thresholdHr);
        out.put("max_hr", maxHr);
        out.put("threshold_pace_run", thresholdPaceRun);
        out.put("css_swim", cssSwim);
        out.put("weekly_hours_target", weeklyHoursTarget);
        out.put("basis", basis);
        return out;
    }

    /** Turns a whole-session average into a one-hour value: the full correction at
     * 20 minutes, none from 60 minutes on, because threshold is one-hour effort. */
    private static double hourFactor(double seconds, double at20Minutes) {
        double share = Math.max(0, Math.min(1, (3600 - seconds) / 2400));
        return 1 + (at20Minutes - 1) * share;
    }

    /** seed_profile_if_empty: infer + persist thresholds ONLY when the athlete
     * has none yet (a first-connect convenience; no-op once any of ftp/threshold_hr/
     * threshold_pace_run/css_swim is set — NOT max_hr/weekly, matching Python).
     * Re-costs activities with the inferred thresholds (recompute_tss) but does
     * NOT rebuild the PMC — the caller (Strava sync / archive import) rebuilds
     * afterward. Returns the inferred map, or null when already seeded. Must run
     * inside the caller's transaction. */
    public static Map<String, Object> seedProfileIfEmpty(int aid, LocalDate today) {
        Athlete a = Athlete.findById(aid);
        if (a == null) return null;
        boolean already = Py.truthy(a.ftp) || Py.truthy(a.thresholdHr)
                || Py.truthy(a.thresholdPaceRun) || Py.truthy(a.cssSwim);
        if (already) return null;
        List<Activity> acts = Activity.list(
                "athleteId = ?1 and (isDuplicate = 0 or isDuplicate is null) order by startDate", aid);
        Map<String, Object> inferred = inferProfile(acts, today);
        saveInferred(a, inferred);          // fill blanks only
        MetricsWrite.recomputeTss(aid);     // re-cost only; caller rebuilds the PMC
        return inferred;
    }

    /** The profile fields the inference may write. */
    public record ProfileValues(Double ftp, Integer thresholdHr, Integer maxHr,
            Double thresholdPaceRun, Double cssSwim, Double weeklyHoursTarget) {

        /** The stored values, or null when the athlete does not exist. */
        public static ProfileValues of(int aid) {
            return of(Athlete.<Athlete>findById(aid));
        }

        private static ProfileValues of(Athlete a) {
            return a == null ? null : new ProfileValues(a.ftp, a.thresholdHr, a.maxHr,
                    a.thresholdPaceRun, a.cssSwim, a.weeklyHoursTarget);
        }

        private void writeTo(Athlete a) {
            a.ftp = ftp;
            a.thresholdHr = thresholdHr;
            a.maxHr = maxHr;
            a.thresholdPaceRun = thresholdPaceRun;
            a.cssSwim = cssSwim;
            a.weeklyHoursTarget = weeklyHoursTarget;
        }
    }

    /** What a seeding run found and what it left behind. */
    public record Seeded(ProfileValues before, ProfileValues after) {

        /** Whether seeding from these activities instead would leave other values. */
        public boolean differsFor(List<Activity> activities, LocalDate today) {
            Athlete scratch = new Athlete();
            before.writeTo(scratch);
            saveInferred(scratch, inferProfile(activities, today));
            return !after.equals(ProfileValues.of(scratch));
        }
    }

    /** Repeats a seeding run after the set of non-duplicate activities changed. Does
     * nothing when any of its values was edited since. Re-costs activities like
     * {@link #seedProfileIfEmpty}; the caller rebuilds the PMC. */
    public static void seedAgain(int aid, Seeded seeded, LocalDate today) {
        Athlete a = Athlete.findById(aid, LockModeType.PESSIMISTIC_WRITE);
        if (a == null || !seeded.after().equals(ProfileValues.of(a))) return;
        seeded.before().writeTo(a);
        seedProfileIfEmpty(aid, today);
    }

    /** save_profile for inferred thresholds: sets only the non-null values
     * (never clears a field inference couldn't compute) and bumps updated_at.
     * The entity is managed inside the caller's transaction, so field mutation
     * flushes on commit — no explicit persist() needed. */
    public static void saveInferred(Athlete a, Map<String, Object> inferred) {
        if (a == null) return;
        boolean changed = false;
        Object v;
        if ((v = inferred.get("ftp")) != null) { a.ftp = ((Number) v).doubleValue(); changed = true; }
        if ((v = inferred.get("threshold_hr")) != null) { a.thresholdHr = ((Number) v).intValue(); changed = true; }
        if ((v = inferred.get("max_hr")) != null) { a.maxHr = ((Number) v).intValue(); changed = true; }
        if ((v = inferred.get("threshold_pace_run")) != null) { a.thresholdPaceRun = ((Number) v).doubleValue(); changed = true; }
        if ((v = inferred.get("css_swim")) != null) { a.cssSwim = ((Number) v).doubleValue(); changed = true; }
        if ((v = inferred.get("weekly_hours_target")) != null) { a.weeklyHoursTarget = ((Number) v).doubleValue(); changed = true; }
        if (changed) {
            a.updatedAt = PyJson.utcNowIso();   // _now_iso(): shared UTC ISO, matches every writer
        }
    }

    private static String fmtPaceKm(double secPerKm) {
        int v = (int) secPerKm;                      // int() truncates toward zero
        return String.format(Locale.ROOT, "%d:%02d/km", v / 60, v % 60);
    }

    private static String fmtPace100(double secPer100) {
        int v = (int) secPer100;
        return String.format(Locale.ROOT, "%d:%02d/100m", v / 60, v % 60);
    }
}
