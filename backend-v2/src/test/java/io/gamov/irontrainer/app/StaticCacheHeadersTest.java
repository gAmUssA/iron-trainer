package io.gamov.irontrainer.app;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.nullValue;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

@QuarkusTest
class StaticCacheHeadersTest {

    @Test
    void hashedFontIsCachedForAYear() {
        given().when().get("/assets/cache-probe.woff2").then()
                .statusCode(200)
                .contentType("font/woff2")
                .header("Cache-Control", "public, max-age=31536000, immutable");
    }

    @Test
    void apiResponseGetsNoStaticCachePolicy() {
        given().when().get("/api/status").then()
                .statusCode(200)
                .header("Cache-Control", nullValue());
    }
}
