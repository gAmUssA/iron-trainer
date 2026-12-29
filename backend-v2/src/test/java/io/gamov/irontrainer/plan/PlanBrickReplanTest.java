package io.gamov.irontrainer.plan;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** LLM replan falls back to the template when the week misses brick rules. */
@QuarkusTest
@QuarkusTestResource(value = WireMockAnthropic.class, restrictToAnnotatedClass = true)
class PlanBrickReplanTest {

    @BeforeEach
    void reset() {
        WireMockAnthropic.wm.resetAll();
    }

    @Test
    void weekWithoutABrickFallsBackToTheTemplate() {
        String weekStart = loadingWeekStart();
        WireMockAnthropic.stubReply("{\"workouts\":["
                + "{\"date\":\"" + weekStart + "\",\"sport\":\"Run\",\"durationSec\":3600,\"steps\":[]}"
                + "]}");

        given().when().post("/api/plan/replan-week?week_start=" + weekStart).then()
                .statusCode(200)
                .body("llm_used", equalTo(false));

        assertTrue(weekSports(weekStart).contains("Brick"), weekSports(weekStart).toString());
    }

    @Test
    void weekWithABrickKeepsTheModelPlan() {
        String weekStart = loadingWeekStart();
        WireMockAnthropic.stubReply("{\"workouts\":["
                + "{\"date\":\"" + weekStart + "\",\"sport\":\"Brick\",\"title\":\"Coach brick\","
                + """
                  "durationSec":5400,"steps":[
                    {"type":"steady","durationSec":4680,"target":{"type":"power","low":130,"high":165,"unit":"W"}},
                    {"type":"rest","durationSec":120,"target":{"type":"open"}},
                    {"type":"steady","durationSec":600,"target":{"type":"pace","low":330,"high":360,"unit":"sec_per_km"}}
                  ]}
                  """.stripTrailing()
                + "]}");

        given().when().post("/api/plan/replan-week?week_start=" + weekStart).then()
                .statusCode(200)
                .body("llm_used", equalTo(true))
                .body("workouts", equalTo(1));

        assertEquals(List.of("Brick"), weekSports(weekStart));
        assertEquals(List.of("Coach brick"), weekTitles(weekStart));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> weekWorkouts(String weekStart) {
        LocalDate start = LocalDate.parse(weekStart);
        LocalDate end = start.plusDays(6);
        List<Map<String, Object>> all = given().when().get("/api/plan").then()
                .statusCode(200)
                .extract().path("workouts");
        return all.stream()
                .filter(w -> {
                    LocalDate d = LocalDate.parse((String) w.get("date"));
                    return !d.isBefore(start) && !d.isAfter(end);
                })
                .toList();
    }

    private static List<String> weekSports(String weekStart) {
        return weekWorkouts(weekStart).stream().map(w -> (String) w.get("sport")).toList();
    }

    private static List<String> weekTitles(String weekStart) {
        return weekWorkouts(weekStart).stream().map(w -> (String) w.get("title")).toList();
    }

    @SuppressWarnings("unchecked")
    private static String loadingWeekStart() {
        given().when().post("/api/v2/athletes").then().statusCode(200);
        given().when().post("/api/plan/generate?use_llm=false").then().statusCode(200);
        List<Map<String, Object>> weeks = given().when().get("/api/plan").then()
                .statusCode(200)
                .extract().path("plan.weeks");
        for (Map<String, Object> w : weeks) {
            boolean recovery = Boolean.TRUE.equals(w.get("is_recovery"));
            String phase = String.valueOf(w.get("phase"));
            if (!recovery && !"taper".equals(phase)) {
                return (String) w.get("week_start");
            }
        }
        throw new AssertionError("no loading week");
    }
}
