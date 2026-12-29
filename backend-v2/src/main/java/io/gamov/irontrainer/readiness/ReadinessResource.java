package io.gamov.irontrainer.readiness;

import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.intensity.IntensitySessions;
import io.gamov.irontrainer.metrics.MetricDaily;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GET /api/metrics/readiness/today — the go hard / go easy / rest call from
 * the athlete's own load + recovery. Port of the FastAPI endpoint. */
@Path("/api/metrics/readiness/today")
public class ReadinessResource {

    @Inject
    CurrentAthlete current;

    @GET
    public Map<String, Object> today() {
        return compute(current.require(), null);
    }

    static Map<String, Object> compute(int aid, LocalDate day) {
        List<Map<String, Object>> metrics = new ArrayList<>();
        for (MetricDaily m : MetricDaily.<MetricDaily>list("athleteId = ?1 order by date", aid)) {
            metrics.add(m.toRow());  // shared model_dump() shape (see MetricDaily.toRow)
        }
        List<Map<String, Object>> recovery = new ArrayList<>();
        // recent_recovery(35), newest-first.
        for (DailyRecovery dr : DailyRecovery.<DailyRecovery>find(
                "athleteId = ?1 order by date desc", aid).page(0, 35).list()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("date", dr.date);
            r.put("sleep_h", dr.sleepH);
            r.put("hrv_ms", dr.hrvMs);
            r.put("rhr_bpm", dr.rhrBpm);
            recovery.add(r);
        }
        LocalDate today = day == null ? Readiness.today() : day;
        String intensityReason = IntensitySessions.middleHeavyReason(aid, today);
        var result = Readiness.compute(metrics, recovery, today, intensityReason);
        // The dashboard tolerates a two-day recovery gap. Never notify
        // with a reason or downgrade derived from a previous night.
        if (day != null && recovery.stream().noneMatch(r -> day.toString().equals(r.get("date")))
                && !result.equals(Readiness.compute(metrics, List.of(), today, intensityReason))) {
            return Map.of("status", "stale_recovery");
        }
        return result;
    }
}
