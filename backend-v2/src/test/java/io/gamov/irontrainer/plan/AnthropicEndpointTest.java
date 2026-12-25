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
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.jobs.JobRunner;
import io.gamov.irontrainer.nutrition.NutritionLlm;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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

    private List<Map<String, Object>> weekWith(String... sports) {
        String workouts = Stream.of(sports)
                .map(s -> "{\"date\":\"2027-01-04\",\"sport\":\"" + s + "\",\"durationSec\":14400,\"steps\":[]}")
                .collect(Collectors.joining(","));
        WireMockAnthropic.stubReply("{\"workouts\":[" + workouts + "]}");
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
