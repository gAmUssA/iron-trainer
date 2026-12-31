package io.gamov.irontrainer.coverage;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.coverage.SourceCoverage.Window;
import io.gamov.irontrainer.readiness.DailyRecovery;
import io.gamov.irontrainer.util.Iso;
import io.gamov.irontrainer.whoop.WhoopCycle;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** One source's stored days in a window, with everything the coverage answer needs.
 * {@code rows} counts what {@code values} is counted out of: activities or days. */
record SourceDays(String source, String connection, Instant lastSync, Instant failedSync, LocalDate firstDay,
        Map<LocalDate, List<String>> missingByDay, Predicate<LocalDate> checked, int rows, Map<Value, Integer> values) {

    /** Measured: read from a sensor. Derived: estimated by a device or calculated from other values. */
    record Value(String code, boolean measured) {}

    private static final class Values {
        final Map<Value, Integer> counts = new LinkedHashMap<>();

        void measured(String code, boolean present) {
            counts.merge(new Value(code, true), present ? 1 : 0, Integer::sum);
        }

        void derived(String code, boolean present) {
            counts.merge(new Value(code, false), present ? 1 : 0, Integer::sum);
        }
    }

    static SourceDays strava(int aid, Athlete athlete, LocalDate from, LocalDate today, ZoneId zone, SyncHistory syncs) {
        // Bounds are text: "2026-07-15" sorts after every timestamp of the 14th.
        List<Activity> activities = Activity.list("athleteId = ?1 and startDate >= ?2 and startDate < ?3 "
                        + "and (isDuplicate = 0 or isDuplicate is null) order by startDate",
                aid, from.toString(), today.plusDays(1).toString());
        Map<LocalDate, List<String>> days = new HashMap<>();
        Values values = new Values();
        LocalDate newest = null;
        int rows = 0;
        for (Activity a : activities) {
            LocalDate day = Iso.parseDate(a.startDate);
            if (day == null) {
                continue;
            }
            rows++;
            newest = day;
            boolean guessed = a.tssMethod == null || a.tssMethod.equals("duration") || a.tssMethod.equals("none");
            days.merge(day, guessed ? List.of("load_input") : List.of(), (x, y) -> x.isEmpty() ? y : x);
            values.measured("heart_rate", a.avgHr != null);
            values.measured("power", a.avgPower != null && Integer.valueOf(1).equals(a.hasPowerMeter));
            values.derived("power_estimated", a.avgPower != null && Integer.valueOf(0).equals(a.hasPowerMeter));
            values.derived("load_from_power", "power".equals(a.tssMethod));
            values.derived("load_from_pace", "pace".equals(a.tssMethod));
            values.derived("load_from_hr", "hr".equals(a.tssMethod));
            values.derived("load_from_estimated_power", "power_estimated".equals(a.tssMethod));
            values.derived("load_from_duration", guessed);
        }
        Object[] bounds = bounds("select min(a.startDate), max(a.createdAt) from Activity a where a.athleteId = ?1", aid);
        LocalDate first = Iso.parseDate((String) bounds[0]);
        if (first == null && bounds[0] != null) {
            first = from;
        }
        // Each sync reads on from the newest stored activity, so one sync closes every earlier gap.
        LocalDate syncDay = SourceCoverage.day(syncs.stravaSync(), zone);
        LocalDate newestDay = newest;
        Instant last = SourceCoverage.latest(syncs.stravaSync(), syncs.stravaImport(),
                SourceCoverage.instant((String) bounds[1]));
        return new SourceDays("strava", connection(athlete == null ? null : athlete.stravaRefreshToken, false),
                last, after(syncs.stravaFailed(), last), first, days,
                d -> syncDay != null && d.isBefore(syncDay) || newestDay != null && !d.isAfter(newestDay),
                rows, values.counts);
    }

    static SourceDays whoop(int aid, Athlete athlete, LocalDate from, LocalDate today, ZoneId zone, SyncHistory syncs) {
        List<WhoopCycle> cycles = WhoopCycle.list("athleteId = ?1 and date >= ?2 and date <= ?3 order by date",
                aid, from.toString(), today.toString());
        Map<LocalDate, List<String>> days = new HashMap<>();
        Values values = new Values();
        for (WhoopCycle c : cycles) {
            List<String> missing = new ArrayList<>();
            if (c.recoveryScore == null) missing.add("recovery");
            if (c.asleepH == null) missing.add("sleep");
            // Strain keeps rising until the cycle ends, so an open cycle holds a part of it.
            if (c.dayStrain == null || c.cycleEnd == null) missing.add("strain");
            days.put(LocalDate.parse(c.date), missing);
            values.measured("hrv", c.hrvRmssdMs != null);
            values.measured("resting_hr", c.rhrBpm != null);
            values.derived("sleep", c.asleepH != null);
            values.derived("recovery_score", c.recoveryScore != null);
            values.derived("strain", c.dayStrain != null);
        }
        Object[] bounds = bounds("select min(c.date), max(c.updatedAt) from WhoopCycle c where c.athleteId = ?1", aid);
        Object[] export = bounds("select min(c.date), max(c.date) from WhoopCycle c "
                + "where c.athleteId = ?1 and c.source = 'zip'", aid);
        // An export holds every cycle WHOOP has, so it was read for all days between its ends.
        List<Window> windows = new ArrayList<>(syncs.whoopWindows());
        if (export[0] != null) {
            windows.add(new Window(LocalDate.parse((String) export[0]), LocalDate.parse((String) export[1])));
        }
        Instant last = SourceCoverage.latest(syncs.whoopSync(), SourceCoverage.instant((String) bounds[1]));
        return new SourceDays("whoop",
                connection(athlete == null ? null : athlete.whoopRefreshToken,
                        athlete != null && Boolean.TRUE.equals(athlete.whoopReconnectRequired)),
                last, after(syncs.whoopFailed(), last),
                bounds[0] == null ? null : LocalDate.parse((String) bounds[0]), days,
                d -> windows.stream().anyMatch(w -> w.covers(d)), cycles.size(), values.counts);
    }

    static SourceDays appleHealth(int aid, LocalDate from, LocalDate today, ZoneId zone) {
        List<DailyRecovery> stored = DailyRecovery.list("athleteId = ?1 and date >= ?2 and date <= ?3 order by date",
                aid, from.toString(), today.toString());
        Map<LocalDate, List<String>> days = new HashMap<>();
        Values values = new Values();
        for (DailyRecovery r : stored) {
            List<String> missing = new ArrayList<>();
            if (r.sleepH == null) missing.add("sleep");
            if (r.hrvMs == null) missing.add("hrv");
            if (r.rhrBpm == null) missing.add("resting_hr");
            days.put(LocalDate.parse(r.date), missing);
            boolean stages = r.deepH != null && r.deepH > 0 || r.remH != null && r.remH > 0;
            values.measured("hrv", r.hrvMs != null);
            values.measured("resting_hr", r.rhrBpm != null);
            values.derived("sleep", r.sleepH != null && stages);
            values.derived("sleep_without_stages", r.sleepH != null && !stages);
            values.derived("active_energy", r.activeEnergyKcal != null);
            values.derived("vo2max", r.vo2max != null);
            values.derived("cycling_ftp", r.cyclingFtpW != null);
        }
        Object[] bounds = bounds("select min(r.date), max(r.updatedAt) from DailyRecovery r where r.athleteId = ?1", aid);
        // Every push that stores a day stamps it, so the newest stamp is the last useful push.
        Instant last = SourceCoverage.instant((String) bounds[1]);
        LocalDate pushDay = SourceCoverage.day(last, zone);
        return new SourceDays("apple_health", "push", last, null,
                bounds[0] == null ? null : LocalDate.parse((String) bounds[0]), days,
                d -> pushDay != null && d.isBefore(pushDay), stored.size(), values.counts);
    }

    private static String connection(String refreshToken, boolean reconnect) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return "not_connected";
        }
        return reconnect ? "reconnect" : "connected";
    }

    private static Instant after(Instant failed, Instant lastSync) {
        return failed != null && (lastSync == null || failed.isAfter(lastSync)) ? failed : null;
    }

    private static Object[] bounds(String jpql, int aid) {
        return Activity.getEntityManager().createQuery(jpql, Object[].class).setParameter(1, aid).getSingleResult();
    }
}
