package io.gamov.irontrainer.intensity;

import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.intensity.IntensityDistribution.Week;
import io.gamov.irontrainer.util.Params;
import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GET /api/metrics/intensity-distribution: easy / moderate / hard sessions per week (ADR 0084). */
@Path("/api/metrics/intensity-distribution")
public class IntensityResource {

    private static final int MAX_WEEKS = 104;

    /** Package-visible so tests can freeze it. */
    static Clock clock = Clock.systemDefaultZone();

    @Inject
    CurrentAthlete current;

    @GET
    public Map<String, Object> distribution(@QueryParam("weeks") @DefaultValue("12") String weeksRaw) {
        int weeks = Params.intParam(weeksRaw);
        if (weeks < 1 || weeks > MAX_WEEKS) {
            throw new WebApplicationException(422);
        }
        int aid = current.require();
        LocalDate today = LocalDate.now(clock);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Week w : IntensityDistribution.weekly(IntensitySessions.load(aid, today, weeks), today, weeks)) {
            rows.add(row(w));
        }
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("easy_pct", 80);
        target.put("easy_low_pct", 75);
        target.put("easy_high_pct", 85);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("weeks", rows);
        body.put("target", target);
        body.put("middle_heavy_reason", IntensitySessions.middleHeavyReason(aid, today));
        return body;
    }

    private static Map<String, Object> row(Week w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("week_start", w.weekStart());
        m.put("in_progress", w.inProgress());
        m.put("status", w.status());
        m.put("easy", w.easy());
        m.put("moderate", w.moderate());
        m.put("hard", w.hard());
        m.put("unclassified", w.unclassified());
        m.put("easy_pct", w.easyPct());
        m.put("moderate_pct", w.moderatePct());
        m.put("hard_pct", w.hardPct());
        return m;
    }
}
