package io.gamov.irontrainer.activity;

import io.gamov.irontrainer.auth.CurrentAthlete;
import io.gamov.irontrainer.util.Params;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GET /api/activities — the athlete's activity feed, most-recent first, capped
 * at `limit` in SQL, so a long history is never loaded for a short page.
 * Parity with the FastAPI analytics_router.activities: `count` is the TOTAL
 * (unfiltered) activity count; `duplicates` counts dupes within the
 * returned page. raw_json is fetched with a projection for the page only (the
 * entity does not map it — see Activity). */
@Path("/api/activities")
public class ActivitiesResource {

    @Inject
    CurrentAthlete current;

    @Inject
    EntityManager em;

    @GET
    public Map<String, Object> activities(
            @QueryParam("limit") @DefaultValue("500") String limitRaw,
            @QueryParam("include_duplicates") @DefaultValue("true") String includeDuplicatesRaw) {
        int aid = current.require();
        int limit = Params.intParam(limitRaw);
        boolean includeDuplicates = Params.bool(includeDuplicatesRaw);

        List<Activity> page = newestFirst(aid, includeDuplicates, limit);

        Map<Long, String> rawById = rawJsonFor(aid, page);
        List<Map<String, Object>> out = new ArrayList<>(page.size());
        int dupCount = 0;
        for (Activity a : page) {
            Map<String, Object> dict = a.toDict();
            dict.put("raw_json", rawById.get(a.id));
            out.add(dict);
            if (a.isDuplicate != null && a.isDuplicate != 0) {
                dupCount++;
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("count", (int) Activity.count("athleteId", aid));  // total, unfiltered
        body.put("duplicates", dupCount);
        body.put("activities", out);
        return body;
    }

    /** The first `limit` activities, newest first. A negative limit leaves out that many of
     * the oldest ones (Python's `seq[:limit]`). Equal start dates: the higher id comes first. */
    private static List<Activity> newestFirst(int aid, boolean includeDuplicates, int limit) {
        String filter = includeDuplicates
                ? "athleteId = ?1"
                : "athleteId = ?1 and (isDuplicate = 0 or isDuplicate is null)";
        int stop = limit < 0 ? Params.sliceStop(limit, (int) Activity.count(filter, aid)) : limit;
        if (stop == 0) {
            return List.of();
        }
        return Activity.<Activity>find(filter + " order by startDate desc, id desc", aid)
                .range(0, stop - 1).list();
    }

    /** raw_json for just the page's ids, in one query — avoids mapping the blob
     * on the shared entity (which would eager-load it on every bulk read). */
    private Map<Long, String> rawJsonFor(int aid, List<Activity> page) {
        if (page.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = new ArrayList<>(page.size());
        for (Activity a : page) {
            ids.add(a.id);
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery(
                "SELECT id, raw_json FROM activities WHERE athlete_id = :aid AND id IN (:ids)")
                .setParameter("aid", aid)
                .setParameter("ids", ids)
                .getResultList();
        Map<Long, String> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put(((Number) row[0]).longValue(), (String) row[1]);
        }
        return map;
    }
}
