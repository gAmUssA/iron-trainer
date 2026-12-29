package io.gamov.irontrainer.readiness;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.plan.Plan;
import io.gamov.irontrainer.plan.PlannedWorkout;
import io.gamov.irontrainer.whoop.WhoopApi;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.Response;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.Test;

@QuarkusTest
@TestProfile(ReadinessAlertResourceTest.Profile.class)
class ReadinessAlertResourceTest {
    static final int AID = 7483;
    static final String PATH = "/api/metrics/readiness/alert";

    public static class Profile implements QuarkusTestProfile {
        public Map<String, String> getConfigOverrides() {
            return Map.of("irontrainer.default-athlete-id", String.valueOf(AID),
                    "whoop.client-id", "fixture", "whoop.client-secret", "fixture", "whoop.sync-cron", "off");
        }
    }

    @InjectMock @RestClient WhoopApi api;

    private Response claim() {
        return given().queryParam("zone", "UTC").post(PATH);
    }

    private void update(Runnable change) {
        QuarkusTransaction.requiringNew().run(change);
    }

    @Test
    void onlyAConfirmedWakeAndPlannedSessionCanClaimTheDay() throws InterruptedException {
        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        String now = Instant.now().toString();
        when(api.cycles(any(), any(), any(), anyInt(), any())).thenReturn(
                Map.of("records", List.of(Map.of("id", 42, "start", now, "updated_at", now))));
        when(api.sleep(any(), any(), any(), anyInt(), any())).thenReturn(
                Map.of("records", List.of(Map.of("cycle_id", 42, "end", now))));
        when(api.recovery(any(), any(), any(), anyInt(), any())).thenReturn(
                Map.of("records", List.of(Map.of("cycle_id", 42, "score_state", "SCORED",
                        "score", Map.of("recovery_score", 85)))));
        update(() -> {
            Athlete a = Athlete.findById(AID);
            a.whoopRefreshToken = "fixture";
            a.whoopAccessToken = "fixture";
            a.whoopTokenExpiresAt = Instant.now().getEpochSecond() + 3600;
            Plan plan = new Plan();
            plan.athleteId = AID;
            plan.status = "active";
            plan.persist();
            PlannedWorkout w = new PlannedWorkout();
            w.athleteId = AID;
            w.planId = plan.id;
            w.sport = "Rest";
            w.date = day.toString();
            w.status = "planned";
            w.persist();
            for (int i = 1; i <= 28; i++) {
                MetricDaily m = new MetricDaily();
                m.athleteId = AID;
                m.date = day.minusDays(i).toString();
                m.tss = 30.0;
                m.ctl = 30.0;
                m.atl = 60.0;
                m.persist();
            }
        });
        given().queryParam("zone", "invalid").post(PATH).then().statusCode(400);
        claim().then().statusCode(204);
        update(() -> PlannedWorkout.update("sport = 'Swim' where athleteId = ?1", AID));
        claim().then().statusCode(202);
        Response response = claim();
        for (int i = 0; i < 50 && response.statusCode() == 202; i++) {
            Thread.sleep(100);
            response = claim();
        }
        response.then().statusCode(200).header("Cache-Control", "no-store")
                .body("day", is(day.toString())).body("readiness.call", is("easy"))
                .body("readiness.reasons[0]", containsString("Deep fatigue"));
        claim().then().statusCode(204);
        update(() -> {
            Athlete a = Athlete.findById(AID);
            a.readinessClaimDay = day.minusDays(1);
            a.whoopReconnectRequired = true;
        });
        claim().then().statusCode(204);
        update(() -> {
            Athlete.<Athlete>findById(AID).whoopReconnectRequired = false;
        });
        update(() -> {
            DailyRecovery yesterday = new DailyRecovery();
            yesterday.athleteId = AID;
            yesterday.date = day.minusDays(1).toString();
            yesterday.sleepH = 4.0;
            yesterday.persist();
        });
        claim().then().statusCode(204);
        update(() -> DailyRecovery.delete("athleteId", AID));
        when(api.cycles(any(), any(), any(), anyInt(), any()))
                .thenThrow(new jakarta.ws.rs.WebApplicationException(503));
        given().post("/api/whoop/sync").then().statusCode(503);
        claim().then().statusCode(204);
        update(() -> Job.update("status = 'succeeded', resultJson = ?1 where athleteId = ?2",
                "{\"scored_wake_day\":\"" + day.minusDays(1) + "\"}", AID));
        claim().then().statusCode(204);
    }
}
