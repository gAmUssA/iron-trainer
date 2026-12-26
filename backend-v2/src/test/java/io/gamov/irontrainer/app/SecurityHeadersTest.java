package io.gamov.irontrainer.app;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@QuarkusTest
class SecurityHeadersTest {

    /** An API route, an API 404, a redirect and a health check. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/status", "/api/no-such-route", "/privacy", "/q/health"})
    void everyResponseCarriesTheHeaders(String path) {
        given().redirects().follow(false).when().get(path).then()
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .header("Referrer-Policy", "strict-origin-when-cross-origin")
                .header("Strict-Transport-Security", "max-age=31536000")
                .header("Content-Security-Policy", allOf(
                        containsString("style-src 'self' 'unsafe-inline';"),
                        containsString("font-src 'self';"),
                        containsString("script-src 'self' https://appleid.cdn-apple.com;"),
                        containsString("frame-ancestors 'none'"),
                        not(containsString("unsafe-eval"))));
    }
}
