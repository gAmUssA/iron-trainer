package io.gamov.irontrainer.jobs;

import io.gamov.irontrainer.auth.CurrentAthlete;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Background-job status endpoints — contract parity with FastAPI
 * jobs_router: GET /api/jobs/{id} (athlete-scoped) and GET /api/jobs/summary
 * (latest terminal + active, per kind). */
@Path("/api/jobs")
public class JobResource {

    /** Terminal statuses for the "last called" summary. */
    private static final List<String> TERMINAL = List.of("succeeded", "failed");
    private static final List<String> TERMINAL_OR_ACTIVE =
            List.of("succeeded", "failed", "queued", "running");

    @Inject
    CurrentAthlete current;

    @Inject
    JobRunner jobs;

    /** GET /api/jobs/{id} — the job envelope. Athlete-scoped: a cross-tenant id
     * reads as missing (404), never leaks another athlete's job. Mirrors
     * repo.get_job. */
    @GET
    @Path("/{job_id}")
    public Map<String, Object> getJob(@PathParam("job_id") int jobId) {
        int aid = current.require();
        Job j = Job.findById(jobId);
        if (j == null || j.athleteId == null || j.athleteId != aid) {
            throw new NotFoundException("Job not found");
        }
        return jobs.jobDict(j);
    }

    /** GET /api/jobs/summary — newest terminal job per kind + newest active job
     * per kind (ADR 0029), each map ordered newest id first. */
    @GET
    @Path("/summary")
    public Map<String, Object> summary() {
        int aid = current.require();
        // One statement: max(id) per (kind, terminal-or-active) picks the rows, so
        // only the returned jobs' result_json is read, not the athlete's history.
        List<Job> rows = Job.list(
                "id in (select max(j.id) from Job j where j.athleteId = ?1 and j.status in ?2"
                        + " group by j.kind, case when j.status in ?3 then 1 else 0 end)"
                        + " order by id desc",
                aid, TERMINAL_OR_ACTIVE, TERMINAL);
        Map<String, Object> latest = new LinkedHashMap<>();
        Map<String, Object> active = new LinkedHashMap<>();
        for (Job j : rows) {
            (TERMINAL.contains(j.status) ? latest : active).put(j.kind, jobs.jobDict(j));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("latest", latest);
        out.put("active", active);
        return out;
    }
}
