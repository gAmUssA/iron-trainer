package io.gamov.irontrainer.auth;

import static io.restassured.RestAssured.given;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** On Railway, attempts count per address reported by its edge in X-Real-IP. */
@QuarkusTest
@TestProfile(AttemptLimitBehindProxyTest.Profile.class)
class AttemptLimitBehindProxyTest {

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("irontrainer.railway-environment", "production");
        }
    }

    @Test
    void pairingCountsByEdgeAddress() {
        for (int i = 0; i < 10; i++) {
            claim("198.51.100.7", i, 400);
        }
        claim("198.51.100.7", 10, 429);
        claim("198.51.100.8", 10, 400);
    }

    @Test
    void adminLoginCountsByEdgeAddress() {
        for (int i = 0; i < 10; i++) {
            login("198.51.100.7", i, "wrong", 401);
        }
        login("198.51.100.7", 10, "wrong", 429);
        login("198.51.100.8", 10, "test-admin-pw", 200);
    }

    private static void claim(String edgeAddress, int i, int status) {
        given().header("X-Real-IP", edgeAddress).header("X-Forwarded-For", "203.0.113." + i)
                .contentType("application/json").body("{\"code\":\"badcode0\"}")
                .when().post("/api/device/claim").then().statusCode(status);
    }

    private static void login(String edgeAddress, int i, String password, int status) {
        given().header("X-Real-IP", edgeAddress).header("X-Forwarded-For", "203.0.113." + i)
                .contentType("application/json").body("{\"password\":\"" + password + "\"}")
                .when().post("/api/admin/login").then().statusCode(status);
    }
}
