package io.gamov.irontrainer.readiness;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** GET /api/metrics/readiness/today carries the intensity pattern read from stored activities. */
@QuarkusTest
class ReadinessResourceTest {

    static final String TOKEN = "tok-readiness-intensity";
    static final LocalDate TODAY = LocalDate.of(2026, 7, 14);

    @BeforeEach
    void seed() {
        Readiness.clock = Clock.fixed(Instant.parse("2026-07-14T10:00:00Z"), ZoneOffset.UTC);
        QuarkusTransaction.requiringNew().run(() -> {
            Athlete a = new Athlete();
            a.name = "Readiness";
            a.persist();
            DeviceToken t = new DeviceToken();
            t.athleteId = a.id;
            t.name = "d";
            t.tokenHash = BearerAuthFilter.sha256(TOKEN);
            t.persist();
            for (int ago = 42; ago >= 1; ago--) {
                MetricDaily m = new MetricDaily();
                m.athleteId = a.id;
                m.date = TODAY.minusDays(ago).toString();
                m.tss = 60.0;
                m.ctl = 50.0;
                m.atl = 50.0;
                m.tsb = 0.0;
                m.persist();
            }
            for (int i = 0; i < 9; i++) {
                Activity x = new Activity();
                x.id = i + 1L;
                x.athleteId = a.id;
                x.sport = "Run";
                x.startDate = LocalDate.of(2026, 6, 22).plusWeeks(i / 3) + "T07:00:00Z";
                x.intensityFactor = 0.92;
                x.tssMethod = "pace";
                x.persist();
            }
        });
    }

    @AfterEach
    void cleanUp() {
        Readiness.clock = Clock.systemDefaultZone();
        QuarkusTransaction.requiringNew().run(() -> {
            DeviceToken t = DeviceToken.find("tokenHash", BearerAuthFilter.sha256(TOKEN)).firstResult();
            int aid = t.athleteId;
            Activity.delete("athleteId", aid);
            MetricDaily.delete("athleteId", aid);
            t.delete();
            Athlete.deleteById(aid);
        });
    }

    @Test
    void sustainedMiddleHeavyWeeksLeadAGreenCall() {
        given().header("Authorization", "Bearer " + TOKEN)
                .when().get("/api/metrics/readiness/today")
                .then().statusCode(200)
                .body("call", equalTo("hard"))
                .body("reasons[0]", startsWith("Too much middle: in the last 3 full weeks, 9 of 9 sessions"))
                .body("reasons[1]", startsWith("Load is steady"));
    }
}
