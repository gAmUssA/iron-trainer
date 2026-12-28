package io.gamov.irontrainer.activity;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.util.Params;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** GET /api/activities: page, order, counts and raw_json for a history with duplicates,
 * and how much of that history a short page loads. */
@QuarkusTest
@TestProfile(ActivitiesResourceTest.Profile.class)
class ActivitiesResourceTest {

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.hibernate-orm.statistics", "true");
        }
    }

    static final int HISTORY = 30;

    @Inject
    SessionFactory sessions;

    @Inject
    EntityManager em;

    @Inject
    ObjectMapper json;

    int athleteId;
    long firstId;
    String token;

    /** 30 activities on 30 days, stored in an order unlike their dates; every 5th day is a
     * duplicate, every 7th has no duplicate flag, every 3rd has no raw_json. */
    @BeforeEach
    void seed() {
        token = "tok-" + java.util.UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            athleteId = athlete(token);
            firstId = 990_000_000L + athleteId * 100L;
            for (int i = 0; i < HISTORY; i++) {
                int day = (i * 7) % HISTORY + 1;
                Integer duplicate = day % 5 == 0 ? Integer.valueOf(1) : day % 7 == 0 ? null : Integer.valueOf(0);
                activity(firstId + day, athleteId, day, duplicate, day % 3 == 0 ? null : "{\"day\":" + day + "}");
            }
            int other = athlete("tok-" + java.util.UUID.randomUUID());
            activity(firstId + 90, other, 31, 0, "{\"other\":true}");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"limit=500", "limit=0", "limit=1", "limit=7", "limit=29", "limit=30", "limit=31", "limit=2147483647",
            "limit=-1", "limit=-24", "limit=-29", "limit=-30", "limit=-31", "limit=-2147483648"})
    void sameJsonAsCuttingTheWholeHistoryInMemory(String query) throws JsonProcessingException {
        int limit = Integer.parseInt(query.substring("limit=".length()));
        assertEquals(json.writeValueAsString(wholeHistoryReference(limit, true)), get(query).asString());
        assertEquals(json.writeValueAsString(wholeHistoryReference(limit, false)),
                get(query + "&include_duplicates=false").asString());
    }

    @Test
    void newestFirstWithTotalCountAndDuplicatesOfThePage() {
        Response r = get("limit=7");
        assertEquals(List.of(30, 29, 28, 27, 26, 25, 24), days(r));
        assertEquals(30, r.jsonPath().getInt("count"));
        assertEquals(2, r.jsonPath().getInt("duplicates"));

        r = get("limit=7&include_duplicates=false");
        assertEquals(List.of(29, 28, 27, 26, 24, 23, 22), days(r));
        assertEquals(30, r.jsonPath().getInt("count"));
        assertEquals(0, r.jsonPath().getInt("duplicates"));
    }

    @Test
    void defaultReturnsTheWholeShortHistoryWithDuplicates() {
        given().header("Authorization", "Bearer " + token)
                .when().get("/api/activities").then().statusCode(200)
                .body("activities.size()", equalTo(HISTORY));
    }

    @Test
    void negativeLimitLeavesOutTheOldest() {
        assertEquals(List.of(30, 29, 28), days(get("limit=-27")));
        assertEquals(List.of(29, 28, 27), days(get("limit=-21&include_duplicates=false")));
        assertEquals(List.of(), days(get("limit=-30")));
    }

    @Test
    void equalStartDatesPutTheHigherIdFirst() {
        QuarkusTransaction.requiringNew().run(() -> {
            activity(firstId + 43, athleteId, 31, 0, null);
            activity(firstId + 41, athleteId, 31, 1, null);
            activity(firstId + 42, athleteId, 31, 0, null);
        });
        assertEquals(List.of(43, 42), days(get("limit=2")));
        assertEquals(List.of(43, 42, 41, 30), days(get("limit=4")));
    }

    @Test
    void shortPageLoadsOnlyItsOwnActivities() {
        Statistics stats = sessions.getStatistics();
        stats.clear();
        get("limit=3");
        assertEquals(3, stats.getEntityStatistics(Activity.class.getName()).getLoadCount());
    }

    @Test
    void malformedLimitIs422() {
        given().header("Authorization", "Bearer " + token)
                .when().get("/api/activities?limit=ten").then().statusCode(422);
    }

    /** The response computed the way the endpoint first did: load everything, reverse, cut. */
    private Map<String, Object> wholeHistoryReference(int limit, boolean includeDuplicates) {
        return QuarkusTransaction.requiringNew().call(() -> {
            List<Activity> acts = new ArrayList<>(includeDuplicates
                    ? Activity.<Activity>list("athleteId = ?1 order by startDate", athleteId)
                    : Activity.<Activity>list(
                            "athleteId = ?1 and (isDuplicate = 0 or isDuplicate is null) order by startDate",
                            athleteId));
            Collections.reverse(acts);
            List<Map<String, Object>> out = new ArrayList<>();
            int duplicates = 0;
            for (Activity a : acts.subList(0, Params.sliceStop(limit, acts.size()))) {
                Map<String, Object> row = a.toDict();
                row.put("raw_json", em.createNativeQuery("SELECT raw_json FROM activities WHERE id = :id")
                        .setParameter("id", a.id).getSingleResult());
                out.add(row);
                duplicates += a.isDuplicate != null && a.isDuplicate != 0 ? 1 : 0;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("count", HISTORY);
            body.put("duplicates", duplicates);
            body.put("activities", out);
            return body;
        });
    }

    private Response get(String query) {
        Response r = given().header("Authorization", "Bearer " + token)
                .when().get("/api/activities?" + query);
        r.then().statusCode(200);
        return r;
    }

    private List<Integer> days(Response r) {
        return r.jsonPath().getList("activities.id", Long.class).stream().map(id -> (int) (id - firstId)).toList();
    }

    private static int athlete(String token) {
        Athlete a = new Athlete();
        a.name = "Activities feed";
        a.persist();
        DeviceToken t = new DeviceToken();
        t.athleteId = a.id;
        t.name = "d";
        t.tokenHash = BearerAuthFilter.sha256(token);
        t.persist();
        return a.id;
    }

    private void activity(long id, int athleteId, int day, Integer duplicate, String rawJson) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = athleteId;
        a.sport = "Run";
        a.name = "Day " + day;
        a.startDate = String.format("2024-01-%02dT06:00:00Z", day);
        a.isDuplicate = duplicate;
        a.persistAndFlush();
        em.createNativeQuery("UPDATE activities SET raw_json = cast(:raw as varchar) WHERE id = :id")
                .setParameter("raw", rawJson).setParameter("id", id).executeUpdate();
    }
}
