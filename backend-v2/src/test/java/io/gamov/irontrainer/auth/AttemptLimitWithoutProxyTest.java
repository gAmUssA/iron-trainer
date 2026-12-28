package io.gamov.irontrainer.auth;

import static io.restassured.RestAssured.given;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

/** No proxy header configured: attempts count per socket address. The profile gives
 * the class its own application, so other tests' attempts do not add up here. */
@QuarkusTest
@TestProfile(AttemptLimitWithoutProxyTest.Profile.class)
class AttemptLimitWithoutProxyTest {

    public static class Profile implements QuarkusTestProfile {
    }

    @Test
    void pairingCountsBySocketAddress() {
        for (int i = 0; i < 10; i++) {
            claim(i, 400);
        }
        claim(10, 429);
    }

    @Test
    void adminLoginCountsBySocketAddress() {
        for (int i = 0; i < 9; i++) {
            login(i, "wrong", 401);
        }
        login(9, "test-admin-pw", 200);
        for (int i = 0; i < 10; i++) {
            login(i, "wrong", 401);
        }
        login(10, "wrong", 429);
    }

    private static void claim(int i, int status) {
        given().header("X-Forwarded-For", "203.0.113." + i).header("X-Real-IP", "203.0.113." + i)
                .contentType("application/json").body("{\"code\":\"badcode0\"}")
                .when().post("/api/device/claim").then().statusCode(status);
    }

    private static void login(int i, String password, int status) {
        given().header("X-Forwarded-For", "203.0.113." + i).header("X-Real-IP", "203.0.113." + i)
                .contentType("application/json").body("{\"password\":\"" + password + "\"}")
                .when().post("/api/admin/login").then().statusCode(status);
    }
}
