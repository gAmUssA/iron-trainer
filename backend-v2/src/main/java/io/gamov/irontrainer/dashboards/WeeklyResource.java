package io.gamov.irontrainer.dashboards;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.dashboards.Dashboards.WeeklyRow;
import io.gamov.irontrainer.util.Params;
import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GET /api/metrics/weekly — weekly training volume by sport (parity with the
 * FastAPI analytics_router.weekly). Excludes duplicates (list_activities default). */
@Path("/api/metrics/weekly")
public class WeeklyResource {

    @Inject
    CurrentAthlete current;

    @GET
    public Map<String, Object> weekly(@QueryParam("weeks") @DefaultValue("16") String weeksRaw) {
        int weeks = Params.intParam(weeksRaw);
        int aid = current.require();
        // Five columns of 23: this reads the athlete's whole history on every dashboard load.
        List<Object[]> rows = Activity.getEntityManager()
                .createQuery("select a.startDate, a.sport, a.movingTime, a.distance, a.tss from Activity a"
                        + " where a.athleteId = ?1 and (a.isDuplicate = 0 or a.isDuplicate is null)"
                        + " order by a.startDate", Object[].class)
                .setParameter(1, aid).getResultList();
        List<WeeklyRow> acts = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            acts.add(new WeeklyRow((String) r[0], (String) r[1], (Integer) r[2], (Double) r[3], (Double) r[4]));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("weeks", Dashboards.weeklyVolume(acts, weeks));
        return body;
    }
}
