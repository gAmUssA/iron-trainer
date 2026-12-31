package io.gamov.irontrainer.plan;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.SessionCookie;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.whoop.WhoopCycle;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
@QuarkusTestResource(value = WireMockAnthropic.class, restrictToAnnotatedClass = true)
class ModelInputsTest {
    private int aid;
    private final LocalDate race = LocalDate.now().plusWeeks(12);

    @BeforeEach
    void seed() {
        WireMockAnthropic.wm.resetAll();
        aid = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "STRAVA_SENTINEL";
            a.raceDate = race.toString();
            a.raceDistance = "70.3";
            a.weeklyHoursTarget = 13.75;
            a.ftp = 417.25;
            a.thresholdHr = 183;
            a.maxHr = 209;
            a.thresholdPaceRun = 317.25;
            a.cssSwim = 133.25;
            a.bodyWeightKg = 72.75;
            a.persist();
            Activity run = new Activity();
            run.athleteId = a.id;
            run.id = 987654321L;
            run.name = "STRAVA_SENTINEL";
            run.startDate = LocalDate.now().minusDays(1).toString();
            run.sport = "Run";
            run.distance = 10000.0;
            run.movingTime = 3456;
            run.persist();
            MetricDaily day = new MetricDaily();
            day.athleteId = a.id;
            day.date = run.startDate;
            day.ctl = 97.31;
            day.atl = 75.42;
            day.tsb = 21.89;
            day.persist();
            return a.id;
        });
    }

    private RequestSpecification request() {
        return given().header("Cookie", "session=" + SessionCookie.sign(Map.of("athlete_id", aid), "test-secret-key"))
                .contentType("application/json");
    }

    private String payload() {
        var calls = WireMockAnthropic.wm.findAll(postRequestedFor(urlPathEqualTo("/v1/messages")));
        assertEquals(1, calls.size());
        String body = calls.get(0).getBodyAsString();
        WireMockAnthropic.wm.resetRequests();
        for (String forbidden : List.of("STRAVA_SENTINEL", "987654321", "13.75", "417.25", "317.25", "133.25",
                "97.31", "75.42", "21.89", "max_hr", "form_flag", "current_ctl", "readiness", "compliance",
                "todays_feel", "acwr", "target_tss", "hr_zones", "CTL/ATL/TSB")) {
            assertFalse(body.contains(forbidden), forbidden);
        }
        return body;
    }

    private String generate() {
        WireMockAnthropic.stubSeason();
        assertTrue(request().post("/api/plan/generate").then().statusCode(200).extract().jsonPath().getBoolean("llm_used"));
        return payload();
    }

    @Test
    void inferredAndStoredValuesNeverReachSeasonWeekOrCheckin() {
        String season = generate();
        assertTrue(season.contains(race.toString()));
        assertFalse(season.contains("weekly_hours_target"));
        assertFalse(season.contains("threshold_hr"));
        assertFalse(season.contains("ftp"));
        QuarkusTransaction.requiringNew().run(() -> {
            Athlete a = Athlete.findById(aid);
            a.weeklyHoursTarget = 10.25;
        });
        assertEquals(season, generate());
        String next = PlanTemplate.mondayOf(LocalDate.now()).plusWeeks(1).toString();
        QuarkusTransaction.requiringNew().run(() -> {
            Plan p = Plan.activeFor(aid);
            assertEquals(10.25, p.baseWeeklyHours);
            p.weeksJson = p.weeksJson.replace("\"focus\":", "\"private\":\"STRAVA_SENTINEL\",\"focus\":");
            assertTrue(p.weeksJson.contains("STRAVA_SENTINEL"));
        });
        WireMockAnthropic.stubReply("{\"workouts\":[]}");
        request().post("/api/plan/replan-week?week_start=" + next).then().statusCode(200);
        String week = payload();
        assertTrue(week.contains(next));
        assertTrue(week.contains("phase"));
        request().post("/api/plan/reconcile").then().statusCode(200);
        assertEquals(week, payload());
        request().body(Map.of("inputs", Map.of("note", "STRAVA_SENTINEL")))
                .post("/api/plan/checkin").then().statusCode(200);
        assertEquals(week, payload());
    }

    private void apply(String slug, Map<String, Integer> inputs, boolean manual) {
        int id = request().body(Map.of("test_slug", slug, "inputs", inputs, "manual_entry", manual))
                .post("/api/tests/result").then().statusCode(200).extract().path("id");
        request().post("/api/tests/result/" + id + "/apply").then().statusCode(200);
    }

    @Test
    void onlyAppliedManualTestsAndExplicitHoursAreEligible() {
        apply("bike-ftp-20", Map.of("avg_power_w", 400), false);
        assertFalse(generate().contains("ftp"));
        apply("bike-ftp-20", Map.of("avg_power_w", 300), true);
        apply("run-lthr-30", Map.of("distance_m", 6000, "time_s", 1800, "avg_hr_last20", 167), true);
        apply("swim-css-400-200", Map.of("t400_s", 420, "t200_s", 190), true);
        request().body(Map.of("weekly_hours_target", 8.75, "manual_hours", true))
                .put("/api/athlete/profile").then().statusCode(200);
        String season = generate();
        WireMockAnthropic.stubReply("{\"workouts\":[]}");
        request().post("/api/plan/reconcile").then().statusCode(200);
        for (String body : List.of(season, payload())) {
            for (String pair : List.of("ftp\":285", "threshold_hr\":167", "threshold_pace_run\":300",
                    "css_swim\":115", "weekly_hours_target\":8.75")) {
                assertTrue(body.replace("\\\"", "\"").contains(pair), pair);
            }
        }
    }

    @Test
    void missingSourceAndLaterProfileChangesFailClosed() {
        int id = request().body(Map.of("test_slug", "bike-ftp-20", "inputs", Map.of("avg_power_w", 400)))
                .post("/api/tests/result").then().statusCode(200).extract().path("id");
        request().post("/api/tests/result/" + id + "/apply").then().statusCode(200);
        request().body(Map.of("weekly_hours_target", 13.75)).put("/api/athlete/profile").then().statusCode(200);
        String legacy = generate();
        assertFalse(legacy.contains("ftp"));
        assertFalse(legacy.contains("weekly_hours_target"));

        apply("bike-ftp-20", Map.of("avg_power_w", 300), true);
        request().body(Map.of("weekly_hours_target", 8.75, "manual_hours", true))
                .put("/api/athlete/profile").then().statusCode(200);
        request().body(Map.of("weekly_hours_target", 11.25, "ftp", 382))
                .put("/api/athlete/profile").then().statusCode(200);
        assertEquals(legacy, generate());
    }

    @Test
    void whoopAnalysisUsesOnlyWhoopHistory() {
        QuarkusTransaction.requiringNew().run(() -> {
            WhoopCycle cycle = new WhoopCycle();
            cycle.athleteId = aid;
            cycle.date = LocalDate.now().toString();
            cycle.source = "zip";
            cycle.hrvRmssdMs = 66.7;
            cycle.persist();
        });
        WireMockAnthropic.stubReply("analysis");
        request().post("/api/whoop/insights/analyze").then().statusCode(200);
        String body = payload();
        assertTrue(body.contains("66.7"));
        assertFalse(body.contains("weekly_hours_target"));
    }

    @Test
    void projectedSplitsChangeLocalFuelingButLeaveTheEntireRequestIdentical() {
        String path = "/api/nutrition/race-day";
        WireMockAnthropic.stubReply("{\"summary\":\"fuel\",\"items\":[]}");
        String before = request().get(path).then().statusCode(200).extract().asString();
        request().post(path + "/regenerate").then().statusCode(200);
        String first = payload();
        assertTrue(first.contains("72.75"));
        assertTrue(first.contains("10800"));
        QuarkusTransaction.requiringNew().run(() -> {
            Athlete a = Athlete.findById(aid);
            a.cssSwim = 93.0;
            a.thresholdPaceRun = 260.0;
            a.weeklyHoursTarget = 11.0;
        });
        assertNotEquals(before, request().get(path).then().statusCode(200).extract().asString());
        request().post(path + "/regenerate").then().statusCode(200);
        assertEquals(first, payload());
    }
}
