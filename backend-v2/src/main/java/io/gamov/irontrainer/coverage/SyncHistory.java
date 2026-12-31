package io.gamov.irontrainer.coverage;

import io.gamov.irontrainer.coverage.SourceCoverage.Window;
import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.util.PyJson;
import io.quarkus.logging.Log;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** What the job table proves about past syncs. Syncs that ran outside a job leave no trace here. */
record SyncHistory(Instant stravaSync, Instant stravaImport, Instant stravaFailed,
        Instant whoopSync, Instant whoopFailed, List<Window> whoopWindows) {

    static SyncHistory load(int aid, LocalDate from, ZoneId zone) {
        Instant stravaSync = newest(aid, "sync", "succeeded");
        Instant stravaImport = newest(aid, "import", "succeeded");
        List<Window> whoop = new ArrayList<>();
        // A day's margin: finished_at is UTC text and the window starts on a local day.
        List<Job> jobs = Job.list("athleteId = ?1 and status = 'succeeded' and finishedAt >= ?2 "
                + "and kind in ('checkin', 'whoop_sync') order by id", aid, from.minusDays(1).toString());
        for (Job job : jobs) {
            Instant finished = SourceCoverage.instant(job.finishedAt);
            Map<?, ?> result = result(job);
            if (finished == null || result == null) {
                continue;
            }
            if ("checkin".equals(job.kind)) {
                // A check-in succeeds even when its Strava sync did not.
                if (result.get("synced") != null) {
                    stravaSync = SourceCoverage.latest(stravaSync, finished);
                }
            } else if (result.get("from") instanceof String start && SourceCoverage.instant(start) != null) {
                // WhoopSync starts at midnight UTC of the first day it asks for.
                whoop.add(new Window(SourceCoverage.day(SourceCoverage.instant(start), ZoneOffset.UTC),
                        SourceCoverage.day(finished, zone)));
            }
        }
        return new SyncHistory(stravaSync, stravaImport, newest(aid, "sync", "failed"),
                newest(aid, "whoop_sync", "succeeded"), newest(aid, "whoop_sync", "failed"), whoop);
    }

    private static Instant newest(int aid, String kind, String status) {
        return SourceCoverage.instant(Job.getEntityManager().createQuery(
                        "select max(j.finishedAt) from Job j where j.athleteId = ?1 and j.kind = ?2 and j.status = ?3",
                        String.class)
                .setParameter(1, aid).setParameter(2, kind).setParameter(3, status).getSingleResult());
    }

    private static Map<?, ?> result(Job job) {
        if (job.resultJson == null) {
            return null;
        }
        try {
            return PyJson.loads(job.resultJson) instanceof Map<?, ?> m ? m : null;
        } catch (RuntimeException unreadable) {
            Log.warnf("Job %d has an unreadable result, so its sync is not counted as coverage.", job.id);
            return null;
        }
    }
}
