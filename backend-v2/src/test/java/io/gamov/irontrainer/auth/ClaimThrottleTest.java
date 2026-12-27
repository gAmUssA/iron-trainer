package io.gamov.irontrainer.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ClaimThrottleTest {

    private long now = TimeUnit.HOURS.toNanos(1);
    private final ClaimThrottle throttle = new ClaimThrottle(() -> now);

    private void advanceSeconds(long seconds) {
        now += TimeUnit.SECONDS.toNanos(seconds);
    }

    private void fail(String client, int times) {
        for (int i = 0; i < times; i++) {
            throttle.recordFailure(client);
        }
    }

    @Test
    void tenFailuresInTheWindowReachTheLimit() {
        fail("a", 9);
        assertFalse(throttle.throttled("a"));
        fail("a", 1);
        assertTrue(throttle.throttled("a"));
    }

    @Test
    void theLimitLiftsOnceTheWindowHasPassed() {
        fail("a", 10);
        advanceSeconds(60);
        assertTrue(throttle.throttled("a"));
        advanceSeconds(1);
        assertFalse(throttle.throttled("a"));
    }

    @Test
    void theWindowSlidesOverSpreadOutFailures() {
        fail("a", 5);
        advanceSeconds(40);
        fail("a", 5);
        assertTrue(throttle.throttled("a"));
        advanceSeconds(30);
        assertFalse(throttle.throttled("a"), "the first five are older than the window");
        fail("a", 5);
        assertTrue(throttle.throttled("a"), "five recent and five new failures count together");
    }

    @Test
    void twoClientsAreCountedSeparately() {
        fail("a", 10);
        fail("b", 9);
        assertTrue(throttle.throttled("a"));
        assertFalse(throttle.throttled("b"));
        throttle.clear("b");
        assertTrue(throttle.throttled("a"));
    }

    @Test
    void aSuccessClearsTheFailures() {
        fail("a", 9);
        throttle.clear("a");
        fail("a", 9);
        assertFalse(throttle.throttled("a"));
        fail("a", 1);
        throttle.clear("a");
        assertFalse(throttle.throttled("a"));
        assertEquals(0, throttle.trackedClients());
    }

    @Test
    void expiredClientsAreForgottenWithoutReturning() {
        fail("below", 3);
        fail("at", 10);
        assertEquals(2, throttle.trackedClients());
        advanceSeconds(61);
        throttle.throttled("someone-else");
        assertEquals(0, throttle.trackedClients());
    }

    @Test
    void checkingAClientWithoutFailuresStoresNothing() {
        assertFalse(throttle.throttled("a"));
        assertEquals(0, throttle.trackedClients());
    }

    @Test
    void manyClientsStayWithinTheCapAndKeepTheLimit() {
        fail("at-limit", 10);
        for (int i = 0; i < 100_000; i++) {
            String client = "client-" + i;
            assertFalse(throttle.throttled(client), "new clients are still served");
            throttle.recordFailure(client);
            assertTrue(throttle.trackedClients() <= 10_000);
        }
        assertTrue(throttle.throttled("at-limit"));
        fail("newcomer", 10);
        assertTrue(throttle.throttled("newcomer"), "the limit still applies at the cap");
    }

    @Test
    void manyClientsAtTheLimitStayWithinTheCap() {
        for (int i = 0; i < 12_000; i++) {
            fail("client-" + i, 10);
        }
        assertEquals(5_000, throttle.trackedClients());
        assertTrue(throttle.throttled("client-11999"));
        assertFalse(throttle.throttled("newcomer"));
    }
}
