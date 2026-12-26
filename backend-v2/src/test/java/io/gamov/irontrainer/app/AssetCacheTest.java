package io.gamov.irontrainer.app;

import static io.restassured.RestAssured.given;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

@QuarkusTest
class AssetCacheTest {

    /** A 404 kept for a year would hide the file from that browser after the deploy finishes. */
    @Test
    void missingAssetIsNotRemembered() {
        given().when().get("/assets/not-deployed-yet.js").then()
                .statusCode(404)
                .header("Cache-Control", "no-store");
    }

    @Test
    void presentAssetIsCachedForAYear() {
        given().when().get("/assets/asset-probe.js").then()
                .statusCode(200)
                .header("Cache-Control", "public, max-age=31536000, immutable");
    }

    @Test
    void serviceWorkerIsCheckedOnEveryVisit() {
        given().when().get("/sw.js").then()
                .header("Cache-Control", "no-cache");
    }
}
