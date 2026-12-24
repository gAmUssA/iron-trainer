package io.gamov.irontrainer.plan;

import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.ext.Provider;
import java.util.UUID;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/** Adds the session header some Anthropic-compatible hosts require (ADR 0071).
 * Global because the extension builds its REST client itself, so it must skip every other host. */
@Provider
public class AiSessionHeaderFilter implements ClientRequestFilter {

    @Override
    public void filter(ClientRequestContext request) {
        Config config = ConfigProvider.getConfig();
        String header = config.getOptionalValue("irontrainer.ai-session-header", String.class).orElse("");
        if (header.isBlank()) {
            return;
        }
        String aiHost = config.getValue("quarkus.langchain4j.anthropic.base-url", String.class);
        if (request.getUri().toString().startsWith(aiHost)) {
            // Random, so the host cannot link requests to an athlete.
            request.getHeaders().putSingle(header.strip(), UUID.randomUUID().toString());
        }
    }
}
