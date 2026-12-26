package io.gamov.irontrainer.dashboards;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** GET /api/metrics/weekly: the exact response for a seeded history, and what it reads
 * from the database to produce it. */
@QuarkusTest
@TestProfile(WeeklyResourceTest.Profile.class)
class WeeklyResourceTest {

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.hibernate-orm.statistics", "true");
        }
    }

    static final String WEEK_OF_JAN_1 = "{\"week_start\":\"2024-01-01\",\"by_sport\":{"
            + "\"Bike\":{\"hours\":1.5,\"distance_km\":45.1,\"tss\":70.0},"
            + "\"Yoga\":{\"hours\":0.0,\"distance_km\":0.0,\"tss\":0.0},"
            + "\"Run\":{\"hours\":0.7,\"distance_km\":8.0,\"tss\":40.0}},"
            + "\"total_hours\":2.2,\"total_tss\":110.0}";
    static final String WEEK_OF_MAR_11 = "{\"week_start\":\"2024-03-11\",\"by_sport\":{"
            + "\"Swim\":{\"hours\":1.0,\"distance_km\":2.5,\"tss\":30.0}},"
            + "\"total_hours\":1.0,\"total_tss\":30.0}";
    static final String WEEK_OF_MAR_18 = "{\"week_start\":\"2024-03-18\",\"by_sport\":{"
            + "\"Run\":{\"hours\":1.5,\"distance_km\":15.0,\"tss\":80.5}},"
            + "\"total_hours\":1.5,\"total_tss\":80.5}";

    @Inject
    SessionFactory sessions;

    String token;

    @BeforeEach
    void seed() {
        token = "tok-" + java.util.UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            int me = athlete(token);
            int other = athlete("tok-" + java.util.UUID.randomUUID());
            long id = 880_000_000L + me * 100L;

            // Week of Monday 2024-01-01. Raw tss sums to 110.08; the total adds the rounded 70.0 and 40.0.
            activity(id + 1, me, "Bike", "2024-01-01T08:00:00Z", 3600, 30000.0, 50.02, 0);
            activity(id + 2, me, "Bike", "2024-01-02T08:00:00Z", 3600, 30000.0, 999.0, 1);
            activity(id + 3, me, "Bike", "2024-01-03T08:00:00Z", 1800, 15100.0, 20.02, 0);
            activity(id + 4, me, "Yoga", "2024-01-04T10:00:00+00:00", null, null, null, null);
            activity(id + 5, me, "Run", "2024-01-07T23:59:59Z", 2520, 8000.0, 40.04, 0);
            // Nine empty weeks, then two more with activities.
            activity(id + 7, me, "Swim", "2024-03-13T06:00:00Z", 3600, 2500.0, 30.0, 0);
            activity(id + 8, me, "Run", "2024-03-18T06:00:00Z", 5400, 15000.0, 80.5, 0);

            activity(id + 9, other, "Bike", "2024-03-20T06:00:00Z", 36000, 300000.0, 500.0, 0);
        });
    }

    @Test
    void defaultReturnsEveryWeekThatHasActivitiesHoweverOld() {
        assertEquals("{\"weeks\":[" + WEEK_OF_JAN_1 + "," + WEEK_OF_MAR_11 + "," + WEEK_OF_MAR_18 + "]}",
                weekly(""));
    }

    @Test
    void weeksCountsWeeksWithActivitiesNotCalendarWeeks() {
        assertEquals("{\"weeks\":[" + WEEK_OF_MAR_11 + "," + WEEK_OF_MAR_18 + "]}", weekly("?weeks=2"));
        assertEquals("{\"weeks\":[" + WEEK_OF_JAN_1 + "," + WEEK_OF_MAR_11 + "," + WEEK_OF_MAR_18 + "]}",
                weekly("?weeks=3"));
    }

    @Test
    void readsHistoryInOneStatementWithoutLoadingActivityEntities() {
        Statistics stats = sessions.getStatistics();
        stats.clear();

        weekly("");

        // The device token lookup and the activity history.
        assertEquals(2, stats.getPrepareStatementCount());
        assertEquals(0, stats.getEntityStatistics(Activity.class.getName()).getLoadCount());
    }

    private String weekly(String query) {
        return given().header("Authorization", "Bearer " + token)
                .when().get("/api/metrics/weekly" + query)
                .then().statusCode(200).extract().asString();
    }

    private static int athlete(String bearer) {
        Athlete a = new Athlete();
        a.name = "Weekly";
        a.persist();
        DeviceToken t = new DeviceToken();
        t.athleteId = a.id;
        t.name = "d";
        t.tokenHash = BearerAuthFilter.sha256(bearer);
        t.persist();
        return a.id;
    }

    private static void activity(long id, int athleteId, String sport, String startDate,
                                 Integer movingTime, Double distance, Double tss, Integer isDuplicate) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = athleteId;
        a.sport = sport;
        a.startDate = startDate;
        a.name = "Session " + id;
        a.movingTime = movingTime;
        a.distance = distance;
        a.tss = tss;
        a.isDuplicate = isDuplicate;
        a.persist();
    }
}
