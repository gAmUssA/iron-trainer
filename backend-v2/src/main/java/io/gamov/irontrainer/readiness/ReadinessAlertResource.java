package io.gamov.irontrainer.readiness;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.jobs.JobRunner;
import io.gamov.irontrainer.plan.Plan;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.whoop.WhoopSync;
import io.gamov.irontrainer.whoop.WhoopTokens;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

@Path("/api/metrics/readiness/alert")
public class ReadinessAlertResource {
    @Inject CurrentAthlete current;
    @Inject JobRunner jobs;
    @Inject WhoopTokens tokens;
    @Inject WhoopSync sync;
    @Inject ObjectMapper mapper;

    @POST
    @Transactional
    public Response claim(@QueryParam("zone") String zone) throws JsonProcessingException {
        int aid = current.require();
        ZoneId local;
        try {
            local = ZoneId.of(zone == null ? "" : zone);
        } catch (DateTimeException invalid) {
            return Response.status(400).build();
        }
        // Serialize claims across devices. A lost response consumes the day.
        // NO KEY UPDATE lets the job insert check its athlete FK in a separate transaction.
        Athlete.getEntityManager().createNativeQuery("select id from athlete where id = ?1 for no key update")
                .setParameter(1, aid).getResultList();
        Athlete athlete = Athlete.findById(aid);
        var now = Instant.now();
        var day = now.atZone(local).toLocalDate();
        if (athlete == null || athlete.whoopRefreshToken == null || athlete.whoopRefreshToken.isBlank()
                || Boolean.TRUE.equals(athlete.whoopReconnectRequired)
                || athlete.readinessClaimDay != null && !day.isAfter(athlete.readinessClaimDay)) {
            return Response.noContent().build();
        }
        Plan plan = Plan.activeFor(aid);
        if (plan == null || PlannedWorkout.count(
                "athleteId = ?1 and planId = ?2 and date = ?3 and status = 'planned' "
                + "and lower(trim(sport)) not in ('rest', 'off', '')", aid, plan.id, day.toString()) == 0) {
            return Response.noContent().build();
        }

        Job job = Job.find("athleteId = ?1 and kind = 'whoop_sync' order by id desc", aid).firstResult();
        if (job != null && ("running".equals(job.status) || "queued".equals(job.status))) {
            return Response.accepted().build();
        }
        // The ordinary 10am cron is too late for an early swim. Submit once
        // on the first training-day request and let the phone poll briefly.
        if (job != null && (job.createdAt == null || Instant.parse(job.createdAt).isAfter(now))) {
            return Response.noContent().build();
        }
        if (job == null || Instant.parse(job.createdAt).isBefore(day.atStartOfDay(local).toInstant())) {
            if (!tokens.configured()) return Response.noContent().build();
            jobs.submit(aid, "whoop_sync", () -> sync.runSync(aid, false).toRow());
            return Response.accepted().build();
        }
        if (!"succeeded".equals(job.status) || job.finishedAt == null || job.resultJson == null
                || Instant.parse(job.finishedAt).isAfter(now)
                || !day.toString().equals(mapper.readTree(job.resultJson).path("scored_wake_day").asText())) {
            return Response.noContent().build();
        }

        var call = ReadinessResource.compute(aid, day);
        if (!"ok".equals(call.get("status"))) return Response.noContent().build();
        athlete.readinessClaimDay = day;
        return Response.ok(Map.of("day", day.toString(), "readiness", call))
                .header("Cache-Control", "no-store").build();
    }
}
