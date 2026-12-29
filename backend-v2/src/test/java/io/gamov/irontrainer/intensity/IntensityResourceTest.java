package io.gamov.irontrainer.intensity;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class IntensityResourceTest {

    static final String PATH = "/api/metrics/intensity-distribution";
    static final String TOKEN = "tok-intensity";
    static final String OTHER_TOKEN = "tok-intensity-other";

    @BeforeEach
    void seed() {
        IntensityResource.clock = Clock.fixed(Instant.parse("2026-07-14T10:00:00Z"), ZoneOffset.UTC);
        QuarkusTransaction.requiringNew().run(() -> {
            int me = athlete(TOKEN);
            int other = athlete(OTHER_TOKEN);
            long id = 1;
            for (String monday : new String[] {"2026-06-22", "2026-06-29", "2026-07-06"}) {
                for (int i = 0; i < 2; i++) activity(id++, me, monday + "T08:00:00Z", 0.90, "power", null);
                activity(id++, me, monday + "T08:00:00Z", 0.70, "power", 0);
                activity(id++, me, monday + "T08:00:00Z", 0.70, "duration", 0);
                activity(id++, me, monday + "T08:00:00Z", 1.00, "power", 1);
            }
            activity(id, other, "2026-07-06T08:00:00Z", 1.00, "power", 0);
        });
    }

    @AfterEach
    void cleanUp() {
        IntensityResource.clock = Clock.systemDefaultZone();
        QuarkusTransaction.requiringNew().run(() -> {
            for (String token : new String[] {TOKEN, OTHER_TOKEN}) {
                DeviceToken t = DeviceToken.find("tokenHash", BearerAuthFilter.sha256(token)).firstResult();
                Activity.delete("athleteId", t.athleteId);
                int aid = t.athleteId;
                t.delete();
                Athlete.deleteById(aid);
            }
        });
    }

    @Test
    void reportsTheSplitTheTargetAndTheReason() {
        given().header("Authorization", "Bearer " + TOKEN)
                .when().get(PATH + "?weeks=5")
                .then().statusCode(200)
                .body("weeks.week_start",
                        contains("2026-06-15", "2026-06-22", "2026-06-29", "2026-07-06", "2026-07-13"))
                .body("weeks.status", contains("no_sessions", "ok", "ok", "ok", "no_sessions"))
                .body("weeks.in_progress", contains(false, false, false, false, true))
                .body("weeks[3].easy", equalTo(1))
                .body("weeks[3].moderate", equalTo(2))
                .body("weeks[3].hard", equalTo(0))
                .body("weeks[3].unclassified", equalTo(1))
                .body("weeks[3].easy_pct", equalTo(33.3f))
                .body("weeks[3].moderate_pct", equalTo(66.7f))
                .body("weeks[3].hard_pct", equalTo(0.0f))
                .body("weeks[0].easy_pct", nullValue())
                .body("target.easy_pct", equalTo(80))
                .body("target.easy_low_pct", equalTo(75))
                .body("target.easy_high_pct", equalTo(85))
                .body("middle_heavy_reason", containsString("6 of 9 sessions were moderate"));
    }

    @Test
    void theReasonDoesNotDependOnTheRequestedWindow() {
        given().header("Authorization", "Bearer " + TOKEN)
                .when().get(PATH + "?weeks=1")
                .then().statusCode(200)
                .body("weeks", hasSize(1))
                .body("middle_heavy_reason", containsString("6 of 9 sessions were moderate"));
    }

    @Test
    void anotherAthleteSeesOnlyTheirOwnSessions() {
        given().header("Authorization", "Bearer " + OTHER_TOKEN)
                .when().get(PATH)
                .then().statusCode(200)
                .body("weeks", hasSize(12))
                .body("weeks.moderate", everyItem(equalTo(0)))
                .body("weeks[10].hard", equalTo(1))
                .body("weeks[10].status", equalTo("insufficient_data"))
                .body("middle_heavy_reason", nullValue());
    }

    @Test
    void rejectsWindowsOutsideTheLimits() {
        for (String weeks : new String[] {"0", "-1", "105", "x"}) {
            given().header("Authorization", "Bearer " + TOKEN)
                    .when().get(PATH + "?weeks=" + weeks).then().statusCode(422);
        }
        given().header("Authorization", "Bearer " + TOKEN)
                .when().get(PATH + "?weeks=104").then().statusCode(200).body("weeks", hasSize(104));
    }

    private static int athlete(String bearer) {
        Athlete a = new Athlete();
        a.name = "Intensity";
        a.persist();
        DeviceToken t = new DeviceToken();
        t.athleteId = a.id;
        t.name = "d";
        t.tokenHash = BearerAuthFilter.sha256(bearer);
        t.persist();
        return a.id;
    }

    private static void activity(long id, int athleteId, String start, Double intensity, String method,
                                 Integer isDuplicate) {
        Activity a = new Activity();
        a.id = id;
        a.athleteId = athleteId;
        a.sport = "Bike";
        a.startDate = start;
        a.movingTime = 3600;
        a.intensityFactor = intensity;
        a.tssMethod = method;
        a.isDuplicate = isDuplicate;
        a.persist();
    }
}
