package io.gamov.irontrainer.dashboards;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.activity.ActivityHrDrift;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.plan.Plan;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.util.Params;
import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** GET /api/metrics/execution-quality: weekly pace at a fixed heart rate, and how
 * completed sessions compare with what the active plan asked for (ADR 0087). */
@Path("/api/metrics/execution-quality")
public class ExecutionQualityResource {

    @Inject
    CurrentAthlete current;

    @GET
    public Map<String, Object> executionQuality(@QueryParam("days") @DefaultValue("180") String daysRaw) {
        int days = Params.intParam(daysRaw);
        if (days < 0 || days > 3660) {
            throw new WebApplicationException(422);
        }
        int aid = current.require();
        Athlete athlete = Athlete.findById(aid);
        List<Activity> activities = Activity.list(
                "athleteId = ?1 and (isDuplicate = 0 or isDuplicate is null) order by startDate", aid);
        Plan plan = Plan.activeFor(aid);
        List<PlannedWorkout> planned = plan == null ? null : PlannedWorkout.forPlan(aid, plan.id);
        return ExecutionQuality.build(activities, planned,
                athlete == null ? null : athlete.thresholdHr, athlete == null ? null : athlete.maxHr,
                LocalDate.now(), days, ActivityHrDrift.forAthlete(aid));
    }
}
