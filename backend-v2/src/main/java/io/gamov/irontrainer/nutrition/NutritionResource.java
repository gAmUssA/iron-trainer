package io.gamov.irontrainer.nutrition;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.dashboards.RaceReadiness;
import io.gamov.irontrainer.jobs.JobRunner;
import io.gamov.irontrainer.metrics.Metrics.Thresholds;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.metrics.MetricsWrite;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.races.Races;
import io.gamov.irontrainer.util.Params;
import io.gamov.irontrainer.util.PyJson;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jboss.logging.Logger;

/** Nutrition vertical — deterministic fueling reads, contract-parity with
 * FastAPI's /api/nutrition/{workout,daily,race-day}. Bearer/iOS surface. */
@Path("/api/nutrition")
public class NutritionResource {

    private static final Logger LOG = Logger.getLogger(NutritionResource.class);

    @Inject
    CurrentAthlete current;

    @Inject
    Races races;

    @Inject
    NutritionLlm llm;

    @Inject
    SavedRaceDay saved;

    @Inject
    ObjectMapper mapper;

    @Inject
    JobRunner jobs;

    @GET
    @Path("/workout/{workout_id}")
    public Map<String, Object> workoutFueling(@PathParam("workout_id") int workoutId) {
        int aid = current.require();
        PlannedWorkout w = PlannedWorkout.find("id = ?1 and athleteId = ?2", workoutId, aid)
                .firstResult();
        if (w == null) {
            throw new NotFoundException("Workout not found");
        }
        Athlete a = Athlete.findById(aid);
        LOG.debugf("Nutrition workout fueling: athlete=%d workout=%d", aid, workoutId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("workout_id", workoutId);
        out.put("fueling", Nutrition.computeWorkoutFueling(
                w.durationS, w.intensity,
                a == null ? null : a.gelCarbG,
                a == null ? null : a.bodyWeightKg,
                a == null ? null : a.sweatRateLH));
        return out;
    }

    @GET
    @Path("/daily")
    public Map<String, Object> daily() {
        int aid = current.require();
        Athlete a = Athlete.findById(aid);
        LOG.debugf("Nutrition daily: athlete=%d", aid);
        return Nutrition.computeDaily(
                a == null ? null : a.bodyWeightKg,
                a == null ? null : a.weeklyHoursTarget);
    }

    /** The athlete's saved AI plan while its inputs are unchanged, else the deterministic plan.
     * Never calls the model (ADR 0079). */
    @GET
    @Path("/race-day")
    public Map<String, Object> raceDay() {
        int aid = current.require();
        LOG.debugf("Nutrition race-day: athlete=%d", aid);
        RaceDayCtx ctx = assemble(aid);
        return saved.find(aid, inputsHash(ctx)).orElse(ctx.base());
    }

    /** POST /api/nutrition/race-day/regenerate — LLM-generated timeline over the
     * deterministic prior, always safety-validated; falls back to the
     * deterministic plan when the LLM is unavailable. Port of
     * nutrition_router.race_day_regenerate. With ?async=1 the work runs as a
     * background job (kind "nutrition_regen") and the response is {"job": <dict>}
     * to be polled at GET /api/jobs/{id}; the LLM call can take up to 60s, so the
     * async path keeps the request sub-second. */
    @POST
    @Path("/race-day/regenerate")
    public Map<String, Object> raceDayRegenerate(@QueryParam("async") String asyncParam) {
        int aid = current.require();
        if (Params.boolOr(asyncParam, false)) {
            Map<String, Object> env = new LinkedHashMap<>();
            env.put("job", jobs.submit(aid, SavedRaceDay.JOB_KIND, () -> regenerateRaceDay(aid)));
            return env;
        }
        return regenerateRaceDay(aid);
    }

    private Map<String, Object> regenerateRaceDay(int aid) {
        // DB reads in a tx; the LLM call runs OUTSIDE it (external, may be slow).
        RaceDayCtx ctx = QuarkusTransaction.requiringNew().call(() -> assemble(aid));
        try {
            NutritionLlm.Result r = llm.generate(
                    json(ctx.promptProfile()), json(ctx.distance()), json(ctx.promptItems()));
            LOG.infof("Race-day nutrition regenerated with LLM: athlete=%d items=%d", aid, r.items().size());
            Map<String, Object> plan = Nutrition.applyLlmTimeline(ctx.base(), r.summary(), r.items());
            plan.put(SavedRaceDay.GENERATED_AT, PyJson.utcNowIso());
            plan.put(SavedRaceDay.HASH, inputsHash(ctx));
            return plan;
        } catch (NutritionLlm.Unavailable e) {
            LOG.infof("Race-day nutrition: LLM unavailable (%s) — deterministic fallback.", e.getMessage());
            Map<String, Object> plan = ctx.base();
            List<String> adjustments = new ArrayList<>();
            adjustments.add("LLM unavailable, showing the deterministic plan.");
            if (plan.get("adjustments") instanceof List<?> existing) {
                for (Object o : existing) adjustments.add(String.valueOf(o));
            }
            plan.put("adjustments", adjustments);
            return plan;
        }
    }

    private String inputsHash(RaceDayCtx ctx) {
        return saved.inputsHash(ctx.profile(), ctx.race(), ctx.readiness(), ctx.base());
    }

    /** Local projections remain part of validation and saved-plan freshness. */
    private RaceDayCtx assemble(int aid) {
        Athlete a = Athlete.findById(aid);
        Map<String, Object> race = races.effectiveRace(a);
        Map<String, Object> readiness = raceReadinessFor(aid, race);
        Map<String, Object> base = Nutrition.computeRaceDayPlan(
                a == null ? null : a.bodyWeightKg,
                a == null ? null : a.gelCarbG,
                a == null ? null : a.sweatRateLH,
                race, readiness);
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("body_weight_kg", a == null ? null : a.bodyWeightKg);
        profile.put("gel_carb_g", a == null ? null : a.gelCarbG);
        profile.put("sweat_rate_l_h", a == null ? null : a.sweatRateLH);
        profile.put("weekly_hours_target", a == null ? null : a.weeklyHoursTarget);
        return new RaceDayCtx(profile, race, readiness, base);
    }

    private record RaceDayCtx(Map<String, Object> profile, Map<String, Object> race,
                              Map<String, Object> readiness, Map<String, Object> base) {
        String distance() {
            return "140.6".equals(race.get("distance")) ? "140.6" : "70.3";
        }

        Map<String, Object> promptProfile() {
            return select(profile, List.of("body_weight_kg", "gel_carb_g", "sweat_rate_l_h"));
        }

        List<Map<String, Object>> promptItems() {
            // Projected leg durations influence every offset and amount in the local base.
            var prior = Nutrition.computeRaceDayPlan((Double) profile.get("body_weight_kg"),
                    (Double) profile.get("gel_carb_g"), (Double) profile.get("sweat_rate_l_h"),
                    Map.of("distance", distance()), null);
            List<Map<String, Object>> items = new ArrayList<>();
            for (Object item : (List<?>) prior.get("items")) {
                items.add(select((Map<?, ?>) item, List.of("phase", "offset_min", "phase_duration_s",
                        "carbs_g", "fluid_ml", "sodium_mg")));
            }
            return items;
        }

        private static Map<String, Object> select(Map<?, ?> source, List<String> keys) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (String key : keys) out.put(key, source.get(key));
            return out;
        }
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            // Should never happen (plain Maps of primitives), but if it does don't
            // feed the LLM an empty prompt silently — log so a wrong plan is
            // traceable. The deterministic prior still guards the output.
            LOG.warnf(e, "Nutrition LLM prompt serialization failed; sending {} for this input.");
            return "{}";
        }
    }

    /** Race-split projection feeding the fueling timeline — same assembly as
     * RaceReadinessResource / FastAPI nutrition_router._readiness(). */
    private static Map<String, Object> raceReadinessFor(int aid, Map<String, Object> race) {
        List<MetricDaily> metrics = MetricDaily.list("athleteId = ?1 order by date", aid);
        Double currentCtl = metrics.isEmpty() ? null : metrics.get(metrics.size() - 1).ctl;
        Map<String, Integer> cutoffs = new LinkedHashMap<>();
        cutoffs.put("swim", (Integer) race.get("cutoff_swim_s"));
        cutoffs.put("bike", (Integer) race.get("cutoff_bike_s"));
        cutoffs.put("finish", (Integer) race.get("cutoff_finish_s"));
        String distance = (String) race.get("distance");
        List<Activity> acts = Activity.list(
                "athleteId = ?1 and (isDuplicate = 0 or isDuplicate is null) order by startDate", aid);
        Thresholds th = MetricsWrite.thresholds(aid);
        return RaceReadiness.raceReadiness(acts, th, currentCtl, cutoffs, distance);
    }
}
