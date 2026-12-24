package io.gamov.irontrainer.plan;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ANTHROPIC_BASE_URL and ANTHROPIC_MODEL reach the wire. */
@QuarkusTest
@QuarkusTestResource(value = WireMockAnthropic.class, restrictToAnnotatedClass = true)
class AnthropicEndpointTest {

    @Inject
    PlanLlm llm;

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

    @Test
    void anErrorFromTheHostIsUnavailableSoCallersFallBack() {
        WireMockAnthropic.wm.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(404)));

        assertThrows(PlanLlm.Unavailable.class, this::adjust);
    }
}
