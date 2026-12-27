package io.gamov.irontrainer.strava;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Analysis;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.metrics.MetricsWrite;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.WebApplicationException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

/** De-duplication over stored activities, with device names from Strava. The detail
 * fetches run OUTSIDE any DB transaction (a per-activity HTTP call must never hold
 * a DB connection open); reads, marks and rebuilds each have their own.
 * Port of services.deduplicate. */
@ApplicationScoped
public class DedupService {

    private static final Logger LOG = Logger.getLogger(DedupService.class);

    // Cap device-detail lookups per run so a big backfill stays responsive and
    // survives rate limits (services.run_sync passes max_fetches=200).
    static final int DEVICE_FETCH_CAP = 200;
    /** Advisory lock class; the second key is the athlete. Used by nothing else. */
    private static final int WRITE_LOCK = 0x57A7A;

    @RestClient
    StravaApi strava;

    @Inject
    StravaTokens tokens;

    /** Athletes whose sync stored new activities since the last lookup pass began. */
    private final Set<Integer> anotherPass = ConcurrentHashMap.newKeySet();

    /** Held until the transaction ends. Sync, import and dedup each rewrite the same
     * activity and PMC rows, so take it before the first read. */
    static void lockWrites(int aid) {
        Activity.getEntityManager()
                .createNativeQuery("select 1 from pg_advisory_xact_lock(?1, ?2)")
                .setParameter(1, WRITE_LOCK).setParameter(2, aid).getSingleResult();
    }

    /** Has a lookup job that is already running go round once more, because the
     * activities it read at its start are no longer all of them. */
    void requestAnotherPass(int aid) {
        anotherPass.add(aid);
    }

    /** The dedup phases (external fetch outside tx; mark+rebuild in tx). Runs
     * either inline or inside a background job; takes the pre-acquired auth token
     * so the connection-guard 409 stays synchronous. */
    public Map<String, Object> rerun(int aid, String auth, boolean fetch, int limit) {
        // limit=0 → all (FastAPI `max_fetches = limit or None`).
        DeviceFetch df = fetch
                ? fetchAndStoreNames(aid, auth, limit == 0 ? null : limit)
                : new DeviceFetch(Map.of(), 0);
        return QuarkusTransaction.requiringNew().call(() -> {
            lockWrites(aid);
            List<Activity> acts = loadActs(aid);
            Dedup.Result d = Dedup.markDuplicates(acts);
            return response(aid, d, df.fetched(), MetricsWrite.rebuildMetrics(aid, acts));
        });
    }

    /** The follow-up of a sync that did not wait for device names. Same result shape
     * as {@link #rerun}. {@code seeded} is null unless that sync inferred thresholds. */
    Map<String, Object> lookUpNamesAndRemark(int aid, Analysis.Seeded seeded) {
        Map<String, Object> out;
        Analysis.Seeded inferred = seeded;
        do {
            anotherPass.remove(aid);
            DeviceFetch df = fetchAndStoreNames(aid, "Bearer " + tokens.validAccessToken(aid), DEVICE_FETCH_CAP);
            Analysis.Seeded forPass = inferred;
            out = QuarkusTransaction.requiringNew().call(() -> applyNames(aid, df, forPass));
            inferred = null;
        } while (anotherPass.contains(aid));
        return out;
    }

    private DeviceFetch fetchAndStoreNames(int aid, String auth, Integer maxFetches) {
        List<Long> need = QuarkusTransaction.requiringNew().call(() ->
                Dedup.clusteredNeedingDevice(loadActs(aid)));
        DeviceFetch df = resolveMissingDeviceNames(need, auth, maxFetches);
        // Own transaction: cache fetched names before the finalize can fail.
        persistDeviceNames(aid, df.devices());
        return df;
    }

    /** Applies newly found names to everything the sync derived without them. Writes
     * nothing when no name was found or no name changed which recording is kept. */
    private static Map<String, Object> applyNames(int aid, DeviceFetch df, Analysis.Seeded seeded) {
        lockWrites(aid);
        List<Activity> acts = loadActs(aid);
        List<Long> keptBefore = keptIds(acts);
        Dedup.Result d = Dedup.markDuplicates(acts);
        LocalDate today = LocalDate.now();
        boolean rebuild = !keptBefore.equals(keptIds(acts));
        Set<Long> named = new HashSet<>();
        df.devices().forEach((id, name) -> { if (name != null && !name.isEmpty()) named.add(id); });
        if (!named.isEmpty()) {
            moveWorkoutMatches(aid, d.clusters(), named);
            List<Activity> kept = acts.stream().filter(a -> a.isDuplicate == 0).toList();
            if (seeded != null && seeded.differsFor(kept, today)) {
                // PMC rows before the athlete row, the order a saved fitness test locks them in.
                MetricDaily.delete("athleteId", aid);
                Analysis.seedAgain(aid, seeded, today);
                rebuild = true;
            }
        }
        int days = rebuild ? MetricsWrite.rebuildMetrics(aid, acts) : (int) MetricDaily.count("athleteId", aid);
        return response(aid, d, df.fetched(), days);
    }

    private static List<Long> keptIds(List<Activity> acts) {
        List<Long> out = new ArrayList<>(acts.size());
        for (Activity a : acts) out.add(a.primaryId);
        return out;
    }

    /** A workout matched to a recording that is now a duplicate would count as zero
     * training until the next reconcile; point it at the recording that is kept. */
    private static void moveWorkoutMatches(int aid, List<List<Activity>> clusters, Set<Long> named) {
        List<Long> dropped = new ArrayList<>();
        for (List<Activity> cluster : clusters) {
            if (cluster.stream().noneMatch(a -> named.contains(a.id))) continue;
            for (Activity a : cluster) if (a.isDuplicate == 1) dropped.add(a.id);
        }
        if (dropped.isEmpty()) return;
        Activity.flush();
        PlannedWorkout.update("matchedActivityId = (select a.primaryId from Activity a"
                + " where a.athleteId = ?1 and a.id = matchedActivityId)"
                + " where athleteId = ?1 and matchedActivityId in ?2", aid, dropped);
    }

    /** list_activities(include_duplicates=True) — ORDER BY start_date so the input
     * order (and same-start_date tie-breaks) matches FastAPI. */
    private static List<Activity> loadActs(int aid) {
        return Activity.list("athleteId = ?1 order by startDate", aid);
    }

    private static Map<String, Object> response(int aid, Dedup.Result d, int deviceFetched, int metricsDays) {
        int deviceRemaining = Dedup.countDeviceless(d.clusters());
        LOG.infof("Dedup: athlete=%d clusters=%d duplicates=%d device_fetched=%d",
                aid, d.clusters().size(), d.duplicates(), deviceFetched);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clusters", d.clusters().size());
        out.put("duplicates", d.duplicates());
        out.put("device_fetched", deviceFetched);
        out.put("device_remaining", deviceRemaining);
        out.put("metrics_days", metricsDays);
        return out;
    }

    /** Resolved device names (id → name; name may be null when Strava reports
     * none) plus the count of successful fetches. */
    public record DeviceFetch(Map<Long, String> devices, int fetched) {}

    /** Fetch device names for the given clustered, device-less activity ids,
     * capped at maxFetches. Breaks on 429 (rate limited — resumes next run since
     * names are cached); other failures skip that activity (best-effort). A
     * successful fetch counts even when Strava reports no device (the name stays
     * null → still "remaining"), matching services.deduplicate. */
    public DeviceFetch resolveMissingDeviceNames(List<Long> needIds, String auth, Integer maxFetches) {
        Map<Long, String> out = new LinkedHashMap<>();
        if (auth == null || needIds.isEmpty()) return new DeviceFetch(out, 0);
        // Mirror services.deduplicate's `need[:max_fetches]` (max_fetches = limit or
        // None): null → all; positive → first N; negative → Python slice
        // need[:-k] = all but the last k (clamped ≥ 0). Never unbounded on misuse.
        int cap;
        if (maxFetches == null) {
            cap = needIds.size();
        } else if (maxFetches < 0) {
            cap = Math.max(0, needIds.size() + maxFetches);
        } else {
            cap = Math.min(maxFetches, needIds.size());
        }
        int fetched = 0;
        for (int i = 0; i < cap; i++) {
            long id = needIds.get(i);
            try {
                Map<String, Object> detail = strava.activityDetail(auth, id);
                Object dn = detail == null ? null : detail.get("device_name");
                out.put(id, dn == null ? null : dn.toString());
                fetched++;
            } catch (WebApplicationException e) {
                int status = e.getResponse() == null ? -1 : e.getResponse().getStatus();
                if (status == 429) break;                 // rate limited — resume next run
                LOG.debugf("device-detail fetch failed for activity %d (HTTP %d)", id, status);
            } catch (RuntimeException e) {
                LOG.debugf("device-detail fetch failed for activity %d: %s", id, e.toString());
            }
        }
        return new DeviceFetch(out, fetched);
    }

    /** Persist fetched device names in their OWN transaction, right after the
     * fetch and BEFORE the mark/seed/rebuild finalize — so a finalize failure
     * doesn't discard names we already spent Strava quota on (the "names are
     * cached, resume next run" guarantee; mirrors repo.set_device_name committing
     * per fetch). Loads only the fetched activities. */
    @Transactional
    public void persistDeviceNames(int aid, Map<Long, String> devices) {
        if (devices.isEmpty()) return;
        lockWrites(aid);
        for (Activity a : Activity.<Activity>list("athleteId = ?1 and id in ?2", aid, devices.keySet())) {
            a.deviceName = devices.get(a.id);   // may be null — Strava reported none
        }
    }
}
