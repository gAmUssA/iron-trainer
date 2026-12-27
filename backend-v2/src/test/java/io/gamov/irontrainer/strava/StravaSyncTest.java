package io.gamov.irontrainer.strava;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** End-to-end sync against a WireMock Strava: token refresh → fetch → map +
 * upsert → dedup → rebuild PMC. Exercises the real Strava REST client over HTTP
 * plus the Dev Services Postgres write path. */
@QuarkusTest
@QuarkusTestResource(value = WireMockStrava.class, restrictToAnnotatedClass = true)
class StravaSyncTest {

    @Inject
    StravaSync sync;

    /** The stub serves fixed ids, so each test starts and ends without them. */
    @BeforeEach
    @AfterEach
    void removeStubbedActivities() {
        QuarkusTransaction.requiringNew().run(() -> Activity.delete("id in ?1", List.of(111L, 222L)));
    }

    @Test
    void syncUpdatesOnlyTheAthletesOwnActivities() {
        int other = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.persist();
            Activity stored = new Activity();
            stored.id = 111L;
            stored.athleteId = a.id;
            stored.sport = "Swim";
            stored.name = "before";
            stored.startDate = "2026-06-01T08:00:00";
            stored.createdAt = "2026-06-01T10:00:00+00:00";
            stored.persist();
            return a.id;
        });
        int aid = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.stravaRefreshToken = "OLD_REFRESH";
            a.stravaTokenExpiresAt = 0L;
            a.persist();
            return a.id;
        });
        String before = rowText(111L);

        Map<String, Object> r = sync.runSync(aid, true);

        assertEquals(before, rowText(111L));
        assertEquals(2, r.get("fetched"));
        assertEquals(2, r.get("upserted"));
        assertEquals(1, r.get("total_activities"));
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(aid, Activity.<Activity>findById(222L).athleteId);
            assertEquals(1, Activity.count("athleteId", other));
        });
    }

    private static String rowText(long id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) Activity.getEntityManager()
                .createNativeQuery("SELECT CAST(a AS text) FROM activities a WHERE a.id = ?1")
                .setParameter(1, id).getSingleResult());
    }

    @Test
    void syncRefreshesTokenUpsertsMapsAndRebuilds() {
        // A connected athlete with an EXPIRED token (expires_at 0) → forces refresh.
        int aid = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.ftp = 250.0;
            a.thresholdPaceRun = 300.0;
            a.stravaRefreshToken = "OLD_REFRESH";
            a.stravaTokenExpiresAt = 0L;
            a.persist();
            return a.id;
        });

        Map<String, Object> r = sync.runSync(aid, true);

        assertEquals(2, r.get("fetched"));
        assertEquals(2, r.get("upserted"));
        assertEquals(2, r.get("total_activities"));
        assertTrue((int) r.get("metrics_days") > 0, "PMC rebuilt from the synced activities");

        QuarkusTransaction.requiringNew().run(() -> {
            Activity ride = Activity.findById(111L);
            assertNotNull(ride, "the Ride was upserted");
            assertEquals("Bike", ride.sport);          // normalize_sport("Ride")
            assertEquals(aid, ride.athleteId);
            assertEquals(1, ride.hasPowerMeter);        // device_watts → power meter
            assertNotNull(ride.tss);
            assertTrue(ride.tss > 0);                   // TSS computed at map time

            // The expired token was refreshed via WireMock and persisted.
            Athlete a = Athlete.findById(aid);
            assertEquals("NEW_TOKEN", a.stravaAccessToken);
            assertEquals("REFRESH2", a.stravaRefreshToken);
            // A refresh_token grant carries no athlete object, so identity is
            // untouched (it's set only on the initial OAuth connect — bean xtre).
            assertNull(a.stravaAthleteId);
        });
    }
}
