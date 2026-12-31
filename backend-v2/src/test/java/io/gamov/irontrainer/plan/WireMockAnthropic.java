package io.gamov.irontrainer.plan;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.util.Map;

/** Stands in for an alternative Anthropic-compatible host, configured only through
 * the operator-facing ANTHROPIC_* variables. */
public class WireMockAnthropic implements QuarkusTestResourceLifecycleManager {

    static final String KEY = "alt-host-key";
    public static final String MODEL = "alt-model";
    static final String SESSION_HEADER = "x-alt-session";

    public static WireMockServer wm;

    static void stubSeason() {
        stubReply("{\"summary\":\"from alt host\",\"weeks\":[]}");
    }

    public static void stubReply(String json) {
        String text = json.replace("\"", "\\\"").replace("\n", "\\n");
        wm.stubFor(post(urlPathEqualTo("/v1/messages")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"" + MODEL + "\","
                        + "\"content\":[{\"type\":\"text\",\"text\":\"" + text + "\"}],"
                        + "\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}")));
    }

    @Override
    public Map<String, String> start() {
        wm = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
        wm.start();
        return Map.of(
                "ANTHROPIC_BASE_URL", "http://127.0.0.1:" + wm.port(),
                "ANTHROPIC_MODEL", MODEL,
                "ANTHROPIC_SESSION_HEADER", SESSION_HEADER,
                "quarkus.langchain4j.anthropic.api-key", KEY);
    }

    @Override
    public void stop() {
        if (wm != null) {
            wm.stop();
        }
    }
}
