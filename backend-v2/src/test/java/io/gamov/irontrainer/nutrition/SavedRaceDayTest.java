package io.gamov.irontrainer.nutrition;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.SessionCookie;
import io.gamov.irontrainer.jobs.Job;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.plan.WireMockAnthropic;
import io.gamov.irontrainer.util.PyJson;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Opening the Nutrition tab shows the last AI plan while its inputs are unchanged (ADR 0079).
 * Only the model's HTTP endpoint is faked. */
@QuarkusTest
@QuarkusTestResource(value = WireMockAnthropic.class, restrictToAnnotatedClass = true)
class SavedRaceDayTest {

    private static final String SECRET = "test-secret-key";
    private static final String RACE_DAY = "/api/nutrition/race-day";

    @Inject
    SessionFactory sessionFactory;

    private final List<Integer> athletes = new ArrayList<>();

    @BeforeEach
    void resetModel() {
        WireMockAnthropic.wm.resetAll();
        modelReplies("First AI plan");
    }

    @AfterEach
    void deleteAthletes() {
        QuarkusTransaction.requiringNew().run(() -> {
            MetricDaily.delete("athleteId in ?1", athletes);
            Athlete.delete("id in ?1", athletes);
        });
        athletes.clear();
    }

    @Test
    void aReturnVisitShowsTheSavedPlanWithoutAnotherModelCall() {
        int aid = newAthlete();
        assertFalse(view(aid).getBoolean("llm_used"));

        JsonPath made = regenerate(aid);
        JsonPath first = view(aid);
        JsonPath second = view(aid);

        assertEquals("First AI plan", first.getString("summary"));
        assertTrue(first.getBoolean("llm_used"));
        assertEquals("AI gel", first.getString("items[0].label"));
        OffsetDateTime.parse(first.getString("generated_at"));
        assertEquals(made.getMap("result"), first.getMap("$"));
        assertEquals(first.getMap("$"), second.getMap("$"));
        assertEquals(1, modelCalls());
    }

    @Test
    void theSavedPlanCostsOneExtraStatement() {
        int aid = newAthlete();
        regenerate(aid);
        Statistics stats = sessionFactory.getStatistics();
        boolean wasEnabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            stats.clear();
            assertTrue(view(aid).getBoolean("llm_used"));
            assertEquals(1, Stream.of(stats.getQueries()).filter(q -> q.contains("from Job")).count());
            assertEquals(0, stats.getEntityStatistics(Job.class.getName()).getLoadCount());
        } finally {
            stats.setStatisticsEnabled(wasEnabled);
        }
    }

    @Test
    void anExplicitRegenerateCallsTheModelAndReplacesTheSavedPlan() {
        int aid = newAthlete();
        regenerate(aid);
        modelReplies("Second AI plan");

        regenerate(aid);

        assertEquals("Second AI plan", view(aid).getString("summary"));
        assertEquals(2, modelCalls());
    }

    @Test
    void aProfileChangeHidesTheSavedPlan() {
        assertStaleAfter(a -> a.bodyWeightKg = 71.0);
        assertStaleAfter(a -> a.gelCarbG = 40.0);
        assertStaleAfter(a -> a.sweatRateLH = 1.3);
        assertStaleAfter(a -> a.weeklyHoursTarget = 12.0);
    }

    @Test
    void aRaceChangeHidesTheSavedPlan() {
        assertStaleAfter(a -> a.raceName = "Another race");
        assertStaleAfter(a -> a.raceDate = "2021-07-01");
        assertStaleAfter(a -> a.raceDistance = "140.6");
        assertStaleAfter(a -> a.cutoffBikeS = 18_000);
    }

    @Test
    void aProjectedSplitChangeHidesTheSavedPlan() {
        assertStaleAfter(a -> a.cssSwim = 105.0);
        assertStaleAfter(a -> a.thresholdPaceRun = 280.0);
    }

    @Test
    void aDailyFitnessChangeKeepsTheSavedPlan() {
        int aid = newAthlete();
        regenerate(aid);

        QuarkusTransaction.requiringNew().run(() -> {
            MetricDaily m = new MetricDaily();
            m.athleteId = aid;
            m.date = "2021-01-02";
            m.tss = 50.0;
            m.ctl = 61.5;
            m.atl = 60.0;
            m.tsb = 1.5;
            m.persist();
        });

        assertEquals("First AI plan", view(aid).getString("summary"));
    }

    @Test
    void anotherModelOrRulesVersionHasAnotherHash() {
        Map<String, Object> in = Map.of("k", 1);
        String now = SavedRaceDay.inputsHash(1, "model-a", in, in, in, in);

        assertEquals(now, SavedRaceDay.inputsHash(1, "model-a", in, in, in, in));
        assertNotEquals(now, SavedRaceDay.inputsHash(1, "model-b", in, in, in, in));
        assertNotEquals(now, SavedRaceDay.inputsHash(2, "model-a", in, in, in, in));
        assertNotEquals(now, SavedRaceDay.inputsHash(1, "model-a", in, in, in, Map.of("k", 2)));
    }

    /** If this fails you changed the prompt: raise RULES_VERSION and paste the new digest. */
    @Test
    void aPromptChangeMustRaiseTheRulesVersion() throws Exception {
        var prompt = Stream.of(NutritionAi.class.getMethods())
                .filter(m -> m.isAnnotationPresent(UserMessage.class)).findFirst().orElseThrow();
        String text = String.join("\n", prompt.getAnnotation(SystemMessage.class).value())
                + "\n" + String.join("\n", prompt.getAnnotation(UserMessage.class).value());
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16);

        assertEquals("2:5368bf8dfdcd18c2", SavedRaceDay.RULES_VERSION + ":" + digest);
    }

    @Test
    void aFailedModelCallFallsBackAndKeepsTheEarlierPlan() {
        int aid = newAthlete();
        regenerate(aid);
        WireMockAnthropic.wm.resetAll();
        WireMockAnthropic.wm.stubFor(post(urlPathEqualTo("/v1/messages")).willReturn(aResponse().withStatus(500)));

        JsonPath failed = regenerate(aid);

        assertFalse(failed.getBoolean("result.llm_used"));
        assertEquals("LLM unavailable, showing the deterministic plan.", failed.getString("result.adjustments[0]"));
        assertFalse(failed.getMap("result").containsKey("generated_at"));
        assertEquals("First AI plan", view(aid).getString("summary"));
    }

    @Test
    void aFailedFirstCallLeavesTheDeterministicPlan() {
        int aid = newAthlete();
        JsonPath before = view(aid);
        WireMockAnthropic.wm.resetAll();
        WireMockAnthropic.wm.stubFor(post(urlPathEqualTo("/v1/messages")).willReturn(aResponse().withStatus(500)));

        regenerate(aid);

        assertEquals(before.getMap("$"), view(aid).getMap("$"));
    }

    @Test
    void neverShowsAnotherAthletesPlan() {
        int mine = newAthlete();
        int theirs = newAthlete();

        String hash = regenerate(theirs).getString("result.inputs_hash");
        assertFalse(view(mine).getBoolean("llm_used"));

        // Identical inputs hash the same, so only the athlete filter separates the two.
        assertEquals(hash, regenerate(mine).getString("result.inputs_hash"));
    }

    @Test
    void oldAndMalformedRowsAreIgnored() {
        int aid = newAthlete();
        Map<String, Object> deterministic = view(aid).getMap("$");
        String hash = regenerate(aid).getString("result.inputs_hash");
        QuarkusTransaction.requiringNew().run(() -> Job.delete("athleteId", aid));
        String tag = "\"inputs_hash\":\"" + hash + "\"";

        for (String row : new String[] {
                null,
                "",
                "{\"summary\":\"before this change\",\"llm_used\":true,\"items\":[{\"phase\":\"bike\"}]}",
                "{" + tag + ",\"llm_used\":true,\"items\":[",
                "[{" + tag + "}]",
                "{" + tag + ",\"llm_used\":true}",
                "{" + tag + ",\"llm_used\":true,\"generated_at\":\"x\",\"race\":{},\"adjustments\":[],\"items\":[]}",
                "{" + tag + ",\"llm_used\":true,\"generated_at\":\"x\",\"race\":{},\"adjustments\":[],\"items\":[1]}",
                "{" + tag + ",\"llm_used\":false,\"generated_at\":\"x\",\"race\":{},\"adjustments\":[],"
                        + "\"items\":[{\"phase\":\"bike\"}]}"}) {
            seed(aid, "nutrition_regen", "succeeded", row);
            assertEquals(deterministic, view(aid).getMap("$"), "row: " + row);
        }
    }

    @Test
    void onlySucceededNutritionJobsCount() {
        int aid = newAthlete();
        Map<String, Object> result = regenerate(aid).getMap("result");
        QuarkusTransaction.requiringNew().run(() -> Job.delete("athleteId", aid));

        seed(aid, "checkin", "succeeded", PyJson.dumps(result));
        seed(aid, "nutrition_regen", "failed", PyJson.dumps(result));
        assertFalse(view(aid).getBoolean("llm_used"));

        seed(aid, "nutrition_regen", "succeeded", PyJson.dumps(result));
        assertTrue(view(aid).getBoolean("llm_used"));
    }

    private void assertStaleAfter(Consumer<Athlete> change) {
        int aid = newAthlete();
        regenerate(aid);
        assertTrue(view(aid).getBoolean("llm_used"));

        QuarkusTransaction.requiringNew().run(() -> change.accept(Athlete.findById(aid)));

        JsonPath plan = view(aid);
        assertFalse(plan.getBoolean("llm_used"));
        assertFalse(plan.getMap("$").containsKey("generated_at"));
    }

    private static void modelReplies(String summary) {
        WireMockAnthropic.stubReply("{\"summary\":\"" + summary + "\",\"items\":[{\"phase\":\"bike\",\"offsetMin\":40,"
                + "\"label\":\"AI gel\",\"carbsG\":90,\"fluidMl\":700,\"sodiumMg\":400,\"notes\":\"sip\"}]}");
    }

    private static int modelCalls() {
        return WireMockAnthropic.wm.findAll(postRequestedFor(urlPathEqualTo("/v1/messages"))).size();
    }

    private static String cookie(int aid) {
        return "session=" + SessionCookie.sign(Map.of("athlete_id", aid), SECRET);
    }

    private static JsonPath view(int aid) {
        return given().header("Cookie", cookie(aid)).when().get(RACE_DAY)
                .then().statusCode(200).extract().jsonPath();
    }

    /** Runs the job the web app runs and returns its finished envelope. */
    private static JsonPath regenerate(int aid) {
        int job = given().header("Cookie", cookie(aid)).when().post(RACE_DAY + "/regenerate?async=1")
                .then().statusCode(200).extract().path("job.id");
        return await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).until(
                () -> given().header("Cookie", cookie(aid)).when().get("/api/jobs/" + job)
                        .then().statusCode(200).extract().jsonPath(),
                j -> "succeeded".equals(j.getString("status")));
    }

    private int newAthlete() {
        int id = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "saved-race-day";
            a.bodyWeightKg = 70.0;
            a.gelCarbG = 25.0;
            a.sweatRateLH = 1.0;
            a.weeklyHoursTarget = 9.0;
            a.cssSwim = 110.0;
            a.thresholdPaceRun = 300.0;
            a.raceName = "Test 70.3";
            a.raceDate = "2021-06-01";
            a.raceDistance = "70.3";
            a.persist();
            return a.id;
        });
        athletes.add(id);
        return id;
    }

    private static void seed(int aid, String kind, String status, String resultJson) {
        QuarkusTransaction.requiringNew().run(() -> {
            Job j = new Job();
            j.athleteId = aid;
            j.kind = kind;
            j.status = status;
            j.createdAt = "2021-01-01T00:00:00.000000+00:00";
            j.finishedAt = j.createdAt;
            j.resultJson = resultJson;
            j.persist();
        });
    }
}
