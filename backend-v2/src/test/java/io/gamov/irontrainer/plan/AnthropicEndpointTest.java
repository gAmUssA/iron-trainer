package io.gamov.irontrainer.plan;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.jobs.JobRunner;
import io.gamov.irontrainer.nutrition.NutritionLlm;
import io.gamov.irontrainer.whoop.WhoopAi;
import io.quarkus.arc.Arc;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ANTHROPIC_BASE_URL and ANTHROPIC_MODEL reach the wire. */
@QuarkusTest
@QuarkusTestResource(value = WireMockAnthropic.class, restrictToAnnotatedClass = true)
class AnthropicEndpointTest {

    @Inject
    PlanLlm llm;

    @Inject
    NutritionLlm nutrition;

    @Inject
    WhoopAi whoop;

    @Inject
    JobRunner jobs;

    @BeforeEach
    void reset() {
        WireMockAnthropic.wm.resetAll();
    }

    private Map<String, Object> adjust() {
        return llm.adjustSeason(Map.of("summary", "template", "weeks", List.of()), "{}", "{}", "{}");
    }

    @Test
    void callsTheConfiguredHostWithItsKeyAndModel() {
        WireMockAnthropic.stubSeason();

        assertEquals("from alt host", adjust().get("summary"));

        WireMockAnthropic.wm.verify(1, postRequestedFor(urlPathEqualTo("/v1/messages"))
                .withHeader("x-api-key", equalTo(WireMockAnthropic.KEY))
                .withRequestBody(matchingJsonPath("$.model", equalTo(WireMockAnthropic.MODEL))));
    }

    /** The web app generates plans and nutrition in background jobs, outside any request. */
    @Test
    void bothClientsWorkInsideABackgroundJob() {
        WireMockAnthropic.stubSeason();
        assertEquals("from alt host", inJob(() -> adjust().get("summary")));

        WireMockAnthropic.stubReply("{\"summary\":\"fuel\",\"items\":[]}");
        assertEquals("fuel", inJob(() -> nutrition.generate("{}", "{}", "{}", "{}").summary()));
    }

    private Object inJob(Supplier<Object> call) {
        CompletableFuture<Object> result = new CompletableFuture<>();
        int athleteId = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "AI job";
            a.persist();
            return a.id;
        });
        jobs.submit(athleteId, "ai-probe", () -> {
            try {
                result.complete(call.get());
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
            return Map.of();
        });
        return result.orTimeout(20, TimeUnit.SECONDS).join();
    }

    @Test
    void eachJobSendsOnlyItsOwnSeasonPrompt() {
        WireMockAnthropic.stubSeason();
        assertJobsSendOnlyTheirOwnPrompt(marker -> llm.adjustSeason(Map.of("weeks", List.of()), marker, "{}", "{}"));
    }

    @Test
    void eachJobSendsOnlyItsOwnWeekPrompt() {
        stubWeek("Run");
        assertJobsSendOnlyTheirOwnPrompt(marker -> llm.generateWeekWorkouts("{}", "{}", marker));
    }

    @Test
    void eachJobSendsOnlyItsOwnNutritionPrompt() {
        WireMockAnthropic.stubReply("{\"summary\":\"fuel\",\"items\":[]}");
        assertJobsSendOnlyTheirOwnPrompt(marker -> nutrition.generate(marker, "{}", "{}", "{}"));
    }

    @Test
    void eachJobSendsOnlyItsOwnWhoopPrompt() {
        WireMockAnthropic.stubReply("analysis");
        assertJobsSendOnlyTheirOwnPrompt(marker -> whoop.analyze(marker, ""));
    }

    @Test
    void differentServicesDoNotShareMessages() {
        WireMockAnthropic.stubSeason();
        inJob(() -> llm.adjustSeason(Map.of("weeks", List.of()), "marker-one", "{}", "{}"));
        WireMockAnthropic.stubReply("{\"summary\":\"fuel\",\"items\":[]}");
        inJob(() -> nutrition.generate("marker-two", "{}", "{}", "{}"));
        WireMockAnthropic.stubReply("analysis");
        inJob(() -> whoop.analyze("marker-three", ""));

        assertEachRequestHoldsOnly("marker-one", "marker-two", "marker-three");
    }

    /** Reconcile plans several weeks in one request. */
    @Test
    void sequentialCallsInOneRequestDoNotAccumulate() {
        assertTrue(Arc.container().requestContext().isActive());
        stubWeek("Run");

        llm.generateWeekWorkouts("marker-one", "{}", "{}");
        llm.generateWeekWorkouts("marker-two", "{}", "{}");
        llm.generateWeekWorkouts("marker-three", "{}", "{}");

        assertEachRequestHoldsOnly("marker-one", "marker-two", "marker-three");
    }

    private void assertJobsSendOnlyTheirOwnPrompt(Function<String, Object> call) {
        inJob(() -> call.apply("marker-one"));
        inJob(() -> call.apply("marker-two"));

        assertEachRequestHoldsOnly("marker-one", "marker-two");
    }

    /** Request n carries exactly one user message, with marker n and no other marker. */
    private static void assertEachRequestHoldsOnly(String... markers) {
        List<LoggedRequest> requests = WireMockAnthropic.wm.findAll(
                postRequestedFor(urlPathEqualTo("/v1/messages")));
        assertEquals(markers.length, requests.size());
        for (String own : markers) {
            List<LoggedRequest> withOwn = requests.stream().filter(r -> r.getBodyAsString().contains(own)).toList();
            assertEquals(1, withOwn.size(), own + " must be in one request only");
            JsonArray messages = new JsonObject(withOwn.get(0).getBodyAsString()).getJsonArray("messages");
            assertEquals(1, messages.size());
            assertEquals("user", messages.getJsonObject(0).getString("role"));
            assertTrue(messages.encode().contains(own));
        }
    }

    @Test
    void readsRepliesWrappedInMarkdown() {
        WireMockAnthropic.stubReply("""
                ```json
                {
                  "summary": "fenced",
                  "weeks": [
                    {"weekIndex": 1, "weekStart": "2026-12-21", "phase": "base", "isRecovery": false,
                     "focus": "Aerobic (Z1-Z2) ~60%, CTL {low}", "targetHours": 8.0, "targetTss": 440.0}
                  ]
                }
                ```""");

        assertEquals("fenced", adjust().get("summary"));
    }

    @Test
    void anUnreadableReplyIsReportedWithoutItsText() {
        WireMockAnthropic.stubReply("{\"summary\":\"private plan\",\"weeks\":\"none\"}");

        String message = assertThrows(PlanLlm.Unavailable.class, this::adjust).getMessage();

        assertFalse(message.contains("private plan"), message);
        assertTrue(message.length() <= 303, message);
    }

    @Test
    void sendsAFreshSessionIdOnEachCall() {
        WireMockAnthropic.stubSeason();

        adjust();
        adjust();

        List<String> ids = WireMockAnthropic.wm.findAll(postRequestedFor(urlPathEqualTo("/v1/messages")))
                .stream().map(r -> r.getHeader(WireMockAnthropic.SESSION_HEADER)).toList();
        assertEquals(2, ids.size());
        ids.forEach(UUID::fromString);
        assertNotEquals(ids.get(0), ids.get(1));
    }

    @Test
    void otherHostsNeverGetTheSessionHeader() throws Exception {
        WireMockServer other = new WireMockServer(options().dynamicPort());
        other.start();
        try {
            other.stubFor(get(anyUrl()).willReturn(aResponse().withStatus(204)));
            QuarkusRestClientBuilder.newBuilder().baseUri(URI.create(other.baseUrl()))
                    .build(Ping.class).ping();
            other.verify(1, getRequestedFor(urlPathEqualTo("/ping"))
                    .withoutHeader(WireMockAnthropic.SESSION_HEADER));
        } finally {
            other.stop();
        }
    }

    private static void stubWeek(String... sports) {
        String workouts = Stream.of(sports)
                .map(s -> "{\"date\":\"2027-01-04\",\"sport\":\"" + s + "\",\"durationSec\":14400,\"steps\":[]}")
                .collect(Collectors.joining(","));
        WireMockAnthropic.stubReply("{\"workouts\":[" + workouts + "]}");
    }

    private List<Map<String, Object>> weekWith(String... sports) {
        stubWeek(sports);
        return llm.generateWeekWorkouts("{}", "{}", "{}");
    }

    @Test
    void sportNamesAreNormalisedSoTheSessionCapApplies() {
        List<Map<String, Object>> week = weekWith("run", " BIKE ", "Swim", "brick", "strength", "rest");

        assertEquals(List.of("Run", "Bike", "Swim", "Brick", "Strength"),
                week.stream().map(w -> w.get("sport")).toList());
        // The 4 h run is cut to the 2.5 h run limit.
        assertEquals(9000, ((Number) PlanValidator.capWeekWorkouts(week).workouts().get(0).get("duration_s")).intValue());
    }

    @Test
    void unknownSportsAndEmptyWeeksFallBack() {
        assertThrows(PlanLlm.Unavailable.class, () -> weekWith("Run", "yoga"));
        assertThrows(PlanLlm.Unavailable.class, () -> weekWith("Rest"));
    }

    @Test
    void asksForEnoughTokensForAThinkingModel() {
        WireMockAnthropic.stubSeason();

        adjust();

        WireMockAnthropic.wm.verify(1, postRequestedFor(urlPathEqualTo("/v1/messages"))
                .withRequestBody(matchingJsonPath("$[?(@.max_tokens >= 16000)]")));
    }

    @Path("/ping")
    interface Ping {
        @GET
        void ping();
    }

    @Test
    void anErrorFromTheHostIsUnavailableSoCallersFallBack() {
        WireMockAnthropic.wm.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(404)));

        assertThrows(PlanLlm.Unavailable.class, this::adjust);
    }
}
