package io.gamov.irontrainer.strava;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.activity.ActivityHrDrift;
import io.gamov.irontrainer.activity.SessionHalves;
import io.gamov.irontrainer.athlete.Analysis;
import io.gamov.irontrainer.jobs.JobRunner;
import io.gamov.irontrainer.metrics.Metrics.Thresholds;
import io.gamov.irontrainer.metrics.MetricsWrite;
import io.gamov.irontrainer.util.Iso;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

/** Strava sync — port of services.run_sync: refresh token → fetch activity
 * summaries → map + upsert → prune old → de-dup (with device-name detail fetch)
 * → seed thresholds if empty → rebuild the PMC. BOTH external phases (activity
 * fetch, device-detail fetch) run OUTSIDE a DB transaction; the DB work is done
 * in QuarkusTransaction phases around them. */
@ApplicationScoped
public class StravaSync {

    private static final Logger LOG = Logger.getLogger(StravaSync.class);
    private static final int PER_PAGE = 200;
    // One bind parameter per id: far below PostgreSQL's limit of 65,535 per statement.
    private static final int LOOKUP_BATCH = 500;

    @Inject
    StravaTokens tokens;

    @Inject
    DedupService dedupService;

    @Inject
    JobRunner jobs;

    @RestClient
    StravaApi strava;

    @ConfigProperty(name = "irontrainer.history-years", defaultValue = "5")
    int historyYears;

    /** Looks the missing device names up before it returns, so the result is final. */
    public Map<String, Object> runSync(int aid, boolean full) {
        return run(aid, full, false);
    }

    /** Returns with the device names already stored. When double recordings lack one,
     * a `dedup` job looks the names up afterwards and corrects what they change. */
    public Map<String, Object> runSyncNamesLater(int aid, boolean full) {
        return run(aid, full, true);
    }

    private Map<String, Object> run(int aid, boolean full, boolean namesLater) {
        String token = tokens.validAccessToken(aid);         // tx: refresh if expired
        Long after = full ? historyCutoffEpoch() : latestActivityEpoch(aid);
        LOG.infof("Strava sync starting (athlete=%d, full=%s, after=%s).", aid, full, after);
        List<Map<String, Object>> raw = fetchAll(token, after);  // external, no tx

        // Phase 1 (tx): upsert + prune, then find clustered activities missing a
        // device name. Counts stashed for the final response.
        Upserted up = QuarkusTransaction.requiringNew().call(() -> {
            DedupService.lockWrites(aid);
            int upserted = upsert(aid, raw);
            int pruned = pruneOld(aid, historyCutoffDate(LocalDate.now()));
            List<Long> need = namesLater ? List.of() : Dedup.clusteredNeedingDevice(
                    Activity.list("athleteId = ?1 order by startDate", aid));
            return new Upserted(upserted, pruned, need);
        });
        // Phase 2 (external, no tx): resolve missing device names from Strava.
        DedupService.DeviceFetch df = dedupService.resolveMissingDeviceNames(
                up.need(), "Bearer " + token, DedupService.DEVICE_FETCH_CAP);
        // Phase 2.5 (tx): cache fetched names before the finalize can fail, so a
        // rebuild/seed error doesn't waste the Strava quota on the next run.
        dedupService.persistDeviceNames(aid, df.devices());
        // Phase 3 (tx): dedup (device-aware) → seed → rebuild → build the response.
        Finalized done = QuarkusTransaction.requiringNew().call(
                () -> finalizeSync(aid, raw.size(), up, df.fetched()));
        if (namesLater && done.deviceRemaining() > 0) startNameLookups(aid, !raw.isEmpty(), done.seeded());
        return done.response();
    }

    /** Submitted before the sync job ends, so a client that reads the job summary
     * right after the result already sees the lookups running. */
    private void startNameLookups(int aid, boolean newActivities, Analysis.Seeded seeded) {
        try {
            if (newActivities) dedupService.requestAnotherPass(aid);
            jobs.submit(aid, "dedup", () -> dedupService.lookUpNamesAndRemark(aid, seeded));
        } catch (RuntimeException e) {
            // The sync is stored and complete without the names; the next one asks again.
            LOG.warnf(e, "Device-name lookups could not start for athlete %d.", aid);
        }
    }

    /** Parse and import a Strava GDPR export. One cutoff serves both steps, so an
     * activity whose file was skipped is always one that the prune deletes.
     * @throws IllegalArgumentException when the ZIP isn't a Strava export. */
    public Map<String, Object> importArchive(int aid, Path zip) {
        return importArchive(aid, zip, historyCutoffDate(LocalDate.now()));
    }

    /** Package-private so tests can fix the cutoff; null keeps all history. */
    Map<String, Object> importArchive(int aid, Path zip, LocalDate cutoff) {
        return runImport(aid, StravaArchive.parse(zip, cutoff), cutoff);
    }

    /** Import pre-parsed activities from a Strava GDPR export (no API needed).
     * Mirrors run_sync's post-steps: upsert → prune → de-dup (LOCAL, no device
     * lookups, since there's no token) → seed thresholds → rebuild the PMC. Port
     * of services.import_archive's tail. `with_streams` counts the activities whose
     * file was read and had power; files older than the cutoff are not read. */
    Map<String, Object> runImport(int aid, List<Map<String, Object>> activities, LocalDate cutoff) {
        int withStreams = 0;
        for (Map<String, Object> a : activities) {
            if (Boolean.TRUE.equals(a.get("device_watts"))) {
                withStreams++;
            }
        }
        final int streams = withStreams;
        return QuarkusTransaction.requiringNew().call(() -> {
            DedupService.lockWrites(aid);
            int upserted = upsert(aid, activities);
            ActivityHrDrift.save(aid, sessionHalves(activities));
            int pruned = pruneOld(aid, cutoff);
            List<Activity> acts = Activity.list("athleteId = ?1 order by startDate", aid);
            Dedup.Result d = Dedup.markDuplicates(acts);   // local (no device fetch)
            Map<String, Object> seeded = Analysis.seedProfileIfEmpty(aid, LocalDate.now());
            int metricsDays = MetricsWrite.rebuildMetrics(aid, acts);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("parsed", activities.size());
            out.put("upserted", upserted);
            out.put("with_streams", streams);
            out.put("pruned_old", pruned);
            out.put("total_activities", acts.size());
            out.put("duplicates_removed", d.duplicates());
            out.put("metrics_days", metricsDays);
            out.put("profile_seeded", seeded != null);
            LOG.infof("Archive import done: parsed=%d upserted=%d streams=%d pruned=%d dups=%d days=%d%s",
                    activities.size(), upserted, streams, pruned, d.duplicates(), metricsDays,
                    seeded != null ? " (thresholds inferred)" : "");
            return out;
        });
    }

    /** The measured halves per activity id. Like the upsert, the last row of an id wins. An
     * activity whose file was not read has none, so what an earlier import measured stays. */
    private static Map<Long, SessionHalves> sessionHalves(List<Map<String, Object>> activities) {
        Map<Long, SessionHalves> out = new LinkedHashMap<>();
        for (Map<String, Object> a : activities) {
            Long id = (Long) a.get("id");
            if (a.get(StravaArchive.SESSION_HALVES) instanceof SessionHalves h && id != 0) {
                out.put(id, h);
            } else {
                out.remove(id);
            }
        }
        return out;
    }

    private record Upserted(int upserted, int pruned, List<Long> need) {}

    /** {@code seeded} is null unless this sync inferred the thresholds. */
    private record Finalized(Map<String, Object> response, int deviceRemaining, Analysis.Seeded seeded) {}

    /** Paginated fetch, mirroring strava.fetch_activities (per_page 200 until a
     * short page). Null `after` is omitted by the client (full history). */
    private List<Map<String, Object>> fetchAll(String accessToken, Long after) {
        String auth = "Bearer " + accessToken;
        List<Map<String, Object>> out = new ArrayList<>();
        int page = 1;
        while (true) {
            List<Map<String, Object>> batch = strava.activities(auth, PER_PAGE, page, after);
            if (batch == null || batch.isEmpty()) break;
            out.addAll(batch);
            if (batch.size() < PER_PAGE) break;
            page++;
            throttle();   // be gentle with rate limits between pages (Python time.sleep(0.2))
        }
        return out;
    }

    /** Inter-page throttle mirroring strava.fetch_activities' time.sleep(0.2). */
    private static void throttle() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Phase 3 (tx): apply the fetched device names, mark duplicates (now
     * device-aware), seed thresholds if the profile is empty (re-costs
     * activities), then rebuild the PMC. Order matches FastAPI run_sync:
     * dedup → seed → rebuild. */
    private Finalized finalizeSync(int aid, int fetchedCount, Upserted up, int deviceFetched) {
        DedupService.lockWrites(aid);
        // Device names already committed (phase 2.5) — this reload sees them.
        List<Activity> acts = Activity.list("athleteId = ?1 order by startDate", aid);
        Dedup.Result d = Dedup.markDuplicates(acts);
        Analysis.ProfileValues before = Analysis.ProfileValues.of(aid);
        Map<String, Object> seeded = Analysis.seedProfileIfEmpty(aid, LocalDate.now());
        int metricsDays = MetricsWrite.rebuildMetrics(aid, acts);
        int deviceRemaining = Dedup.countDeviceless(d.clusters());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("fetched", fetchedCount);
        out.put("upserted", up.upserted());
        out.put("pruned_old", up.pruned());
        out.put("total_activities", acts.size());   // acts is the full list — no extra COUNT
        out.put("duplicates_removed", d.duplicates());
        out.put("duplicate_clusters", d.clusters().size());
        // NOTE: run_sync's response omits device_fetched (only /dedup returns it).
        out.put("device_remaining", deviceRemaining);
        out.put("metrics_days", metricsDays);
        out.put("profile_seeded", seeded != null);
        out.put("inferred_profile", seeded);
        LOG.infof("Strava sync done: fetched=%d upserted=%d pruned=%d dups=%d device_fetched=%d days=%d%s",
                fetchedCount, up.upserted(), up.pruned(), d.duplicates(), deviceFetched, metricsDays,
                seeded != null ? " (thresholds inferred)" : "");
        return new Finalized(out, deviceRemaining,
                seeded == null ? null : new Analysis.Seeded(before, Analysis.ProfileValues.of(aid)));
    }

    /** upsert_activities: map each raw activity, dedup the batch by id, then
     * insert-or-update by Strava id (device_name / is_duplicate are preserved on
     * update — _map_activity doesn't touch them). Only this athlete's rows are read
     * and written; another athlete can store the same id. Returns the number of
     * distinct activities in the input. Package-private for its test. */
    int upsert(int aid, List<Map<String, Object>> raw) {
        Thresholds th = MetricsWrite.thresholds(aid);
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();  // last-wins per id
        for (Map<String, Object> r : raw) {
            // Python filters on a truthy id (`if r.get("id")`), which also drops 0.
            if (!(r.get("id") instanceof Number id) || id.longValue() == 0) continue;
            byId.put(id.longValue(), StravaMapping.mapActivity(r, th, aid));
        }
        Map<Long, Activity> existing = loadByIds(aid, List.copyOf(byId.keySet()));
        for (Map.Entry<Long, Map<String, Object>> e : byId.entrySet()) {
            long id = e.getKey();
            Map<String, Object> m = e.getValue();
            Activity a = existing.get(id);
            boolean isNew = a == null;
            if (isNew) {
                a = new Activity();
                a.id = id;
                a.athleteId = aid;
            }
            applyMapped(a, m, isNew);
            if (isNew) a.persist();
        }
        return byId.size();
    }

    /** The athlete's stored rows among the given ids. */
    private static Map<Long, Activity> loadByIds(int aid, List<Long> ids) {
        Map<Long, Activity> out = new HashMap<>();
        for (int from = 0; from < ids.size(); from += LOOKUP_BATCH) {
            List<Long> batch = ids.subList(from, Math.min(from + LOOKUP_BATCH, ids.size()));
            for (Activity a : Activity.<Activity>list("athleteId = ?1 and id in ?2", aid, batch)) {
                out.put(a.id, a);
            }
        }
        return out;
    }

    private static void applyMapped(Activity a, Map<String, Object> m, boolean isNew) {
        a.sport = (String) m.get("sport");
        a.startDate = (String) m.get("start_date");
        a.name = (String) m.get("name");
        a.movingTime = asInt(m.get("moving_time"));
        a.elapsedTime = asInt(m.get("elapsed_time"));
        a.distance = asDouble(m.get("distance"));
        a.avgPower = asDouble(m.get("avg_power"));
        a.weightedPower = asDouble(m.get("weighted_power"));
        a.avgHr = asDouble(m.get("avg_hr"));
        a.maxHr = asDouble(m.get("max_hr"));
        a.avgSpeed = asDouble(m.get("avg_speed"));
        a.elevationGain = asDouble(m.get("elevation_gain"));
        a.hasPowerMeter = asInt(m.get("has_power_meter"));
        a.indoor = asInt(m.get("indoor"));
        a.tss = asDouble(m.get("tss"));
        a.intensityFactor = asDouble(m.get("intensity_factor"));
        a.tssMethod = (String) m.get("tss_method");
        // created_at is the first-seen timestamp: set once at insert, never on
        // update (Python excludes it from _ACT_UPDATE_COLS).
        if (isNew) a.createdAt = (String) m.get("created_at");
        // device_name / is_duplicate / primary_id intentionally preserved on update.
    }

    /** delete_activities_before(cutoff): drop history older than the retention
     * window. A null cutoff keeps all. */
    private int pruneOld(int aid, LocalDate cutoff) {
        if (cutoff == null) return 0;
        return (int) Activity.delete("athleteId = ?1 and startDate < ?2", aid, cutoff.toString());
    }

    /** history_cutoff_date: today − round(365.25 × history_years) days, or null when
     * history_years is 0 (keep all). Callers pass the host-local today to match
     * Python's date.today() (not UTC — mirrors the metrics-rebuild "today"). */
    LocalDate historyCutoffDate(LocalDate today) {
        return historyYears <= 0 ? null : today.minusDays(Math.round(365.25 * historyYears));
    }

    /** history_cutoff_epoch: the cutoff date at UTC midnight, in unix seconds
     * (full-backfill lower bound; Python combines the local date with tz=utc). */
    private Long historyCutoffEpoch() {
        LocalDate cutoff = historyCutoffDate(LocalDate.now());
        return cutoff == null ? null : cutoff.atStartOfDay().toEpochSecond(ZoneOffset.UTC);
    }

    /** Epoch of the athlete's most recent stored activity, or null (incremental
     * lower bound). Own transaction: runSync's setup runs on the async job thread
     * (no request context), so this read must open its own tx or it throws
     * ContextNotActiveException. Package-private for the async-context regression test. */
    Long latestActivityEpoch(int aid) {
        Activity latest = QuarkusTransaction.requiringNew().call(() ->
                Activity.find("athleteId = ?1 order by startDate desc", aid).firstResult());
        if (latest == null || latest.startDate == null) return null;
        var dt = Iso.parseDateTime(latest.startDate);
        return dt == null ? null : dt.toEpochSecond(ZoneOffset.UTC);
    }

    private static Double asDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    private static Integer asInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }
}
