package io.gamov.irontrainer.coverage;

import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.coverage.SourceCoverage.Run;
import io.gamov.irontrainer.util.Params;
import io.quarkus.logging.Log;
import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GET /api/metrics/source-coverage: which days each source has, which it lacks, and when it last
 * synced (ADR 0088). Reads only. */
@Path("/api/metrics/source-coverage")
public class SourceCoverageResource {

    private static final int MAX_DAYS = 365;

    /** Package-visible so tests can freeze it. */
    static Clock clock = Clock.systemDefaultZone();

    @Inject
    CurrentAthlete current;

    @GET
    public Map<String, Object> coverage(@QueryParam("days") @DefaultValue("90") String daysRaw,
            @QueryParam("zone") String zoneRaw) {
        int days = Params.intParam(daysRaw);
        if (days < 1 || days > MAX_DAYS) {
            throw new WebApplicationException(422);
        }
        ZoneId zone = zone(zoneRaw);
        int aid = current.require();
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate from = today.minusDays(days - 1L);
        Athlete athlete = Athlete.findById(aid);
        SyncHistory syncs = SyncHistory.load(aid, from, zone);

        List<Map<String, Object>> sources = new ArrayList<>();
        for (SourceDays s : List.of(
                SourceDays.strava(aid, athlete, from, today, zone, syncs),
                SourceDays.whoop(aid, athlete, from, today, zone, syncs),
                SourceDays.appleHealth(aid, from, today, zone))) {
            sources.add(row(s, from, today));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from.toString());
        body.put("to", today.toString());
        body.put("sources", sources);
        return body;
    }

    private static ZoneId zone(String raw) {
        if (raw == null || raw.isBlank()) {
            return clock.getZone();
        }
        try {
            return ZoneId.of(raw);
        } catch (DateTimeException invalid) {
            Log.debugf("Rejected time zone: %s", invalid.getMessage());
            throw new WebApplicationException(422);
        }
    }

    private static Map<String, Object> row(SourceDays s, LocalDate from, LocalDate today) {
        List<Run> runs = SourceCoverage.runs(from, today, s.firstDay(), s.missingByDay(), s.checked());
        List<Map<String, Object>> runRows = new ArrayList<>();
        for (Run r : runs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("from", r.from().toString());
            m.put("to", r.to().toString());
            m.put("days", r.days());
            m.put("state", r.state());
            m.put("missing", r.missing());
            runRows.add(m);
        }
        List<Map<String, Object>> values = new ArrayList<>();
        s.values().forEach((v, count) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("value", v.code());
            m.put("kind", v.measured() ? "measured" : "derived");
            m.put("count", count);
            values.add(m);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", s.source());
        out.put("connection", s.connection());
        out.put("last_sync", text(s.lastSync()));
        out.put("failed_sync", text(s.failedSync()));
        out.put("first_day", s.firstDay() == null ? null : s.firstDay().toString());
        out.put("counts", SourceCoverage.counts(runs));
        out.put("runs", runRows);
        out.put("rows", s.rows());
        out.put("values", values);
        return out;
    }

    private static String text(Instant at) {
        return at == null ? null : at.toString();
    }
}
