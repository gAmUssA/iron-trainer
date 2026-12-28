package io.gamov.irontrainer.dashboards;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.gamov.irontrainer.auth.BearerAuthFilter;
import io.gamov.irontrainer.auth.DeviceToken;
import io.gamov.irontrainer.metrics.MetricDaily;
import io.gamov.irontrainer.metrics.Metrics.Thresholds;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

/** Smoke test: /api/metrics/readiness projects splits without a 500. */
@QuarkusTest
class RaceReadinessTest {

    @Test
    void projectsSplits() {
        String token = "rr-" + java.util.UUID.randomUUID();
        LocalDate today = LocalDate.now();
        QuarkusTransaction.requiringNew().run(() -> {
            Athlete a = new Athlete();
            a.name = "RR";
            a.cssSwim = 95.0;
            a.thresholdPaceRun = 300.0;
            a.raceDistance = "70.3";
            a.raceDate = "2026-09-26";
            a.cutoffSwimS = 4200;
            a.cutoffBikeS = 19800;
            a.cutoffFinishS = 30600;
            a.persist();
            DeviceToken t = new DeviceToken();
            t.athleteId = a.id;
            t.name = "d";
            t.tokenHash = BearerAuthFilter.sha256(token);
            t.persist();
            Activity ride = new Activity();
            ride.id = 990401L;
            ride.athleteId = a.id;
            ride.sport = "Bike";
            ride.startDate = today.minusDays(10) + "T08:00:00";
            ride.movingTime = 7200;
            ride.distance = 60000.0;
            ride.avgSpeed = 8.33;
            ride.isDuplicate = 0;
            ride.persist();
        });

        given().header("Authorization", "Bearer " + token)
                .when().get("/api/metrics/readiness")
                .then().statusCode(200)
                .body("legs.swim.seconds", org.hamcrest.Matchers.notNullValue())
                .body("missing", org.hamcrest.Matchers.empty());
    }

    /** Days of history in the fixture; the old code loaded one row per day. */
    private static final int HISTORY_DAYS = 400;

    /** An athlete with thresholds, a race and one ride too old to count. */
    private static int seedAthlete(String token, long rideId) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.name = "CTL";
            a.cssSwim = 95.0;
            a.thresholdPaceRun = 300.0;
            a.raceDistance = "70.3";
            a.raceDate = "2025-09-26";
            a.cutoffSwimS = 4200;
            a.cutoffBikeS = 19800;
            a.cutoffFinishS = 30600;
            a.persist();
            DeviceToken t = new DeviceToken();
            t.athleteId = a.id;
            t.name = "d";
            t.tokenHash = BearerAuthFilter.sha256(token);
            t.persist();
            Activity ride = new Activity();
            ride.id = rideId;
            ride.athleteId = a.id;
            ride.sport = "Bike";
            ride.startDate = "2024-01-05T08:00:00";
            ride.movingTime = 7200;
            ride.distance = 60000.0;
            ride.avgSpeed = 8.33;
            ride.isDuplicate = 0;
            ride.persist();
            return a.id;
        });
    }

    /** One row per day from 2024-01-01, written newest first; CTL climbs 0.1 a day. */
    private static void seedHistory(int aid, double firstCtl) {
        QuarkusTransaction.requiringNew().run(() -> {
            LocalDate first = LocalDate.of(2024, 1, 1);
            for (int i = HISTORY_DAYS - 1; i >= 0; i--) {
                MetricDaily m = new MetricDaily();
                m.athleteId = aid;
                m.date = first.plusDays(i).toString();
                m.tss = 50.0;
                m.ctl = firstCtl + i * 0.1;
                m.atl = 40.0;
                m.tsb = 5.0;
                m.persist();
            }
        });
    }

    private static void removeAthlete(int aid) {
        QuarkusTransaction.requiringNew().run(() -> {
            MetricDaily.delete("athleteId", aid);
            Activity.delete("athleteId", aid);
            DeviceToken.delete("athleteId", aid);
            Athlete.deleteById(aid);
        });
    }

    private static String readinessBody(String currentCtl) {
        return "{\"legs\":{\"swim\":{\"seconds\":1913,\"display\":\"0:31:53\"},"
                + "\"run\":{\"seconds\":6963,\"display\":\"1:56:03\"}},"
                + "\"transitions\":{\"seconds\":480,\"display\":\"0:08:00\"},"
                + "\"total\":{\"seconds\":9356,\"display\":\"2:35:56\"},"
                + "\"current_ctl\":" + currentCtl + ","
                + "\"missing\":[\"bike_speed_history\"],"
                + "\"cutoffs\":["
                + "{\"checkpoint\":\"Swim\",\"limit_s\":4200,\"limit\":\"1:10:00\",\"projected_s\":1913,"
                + "\"projected\":\"0:31:53\",\"margin_s\":2287,\"margin\":\"+0:38:06\",\"ok\":true},"
                + "{\"checkpoint\":\"Bike\",\"limit_s\":19800,\"limit\":\"5:30:00\",\"projected_s\":null,\"ok\":null},"
                + "{\"checkpoint\":\"Finish\",\"limit_s\":30600,\"limit\":\"8:30:00\",\"projected_s\":null,\"ok\":null}],"
                + "\"note\":\"Projection at current fitness from your thresholds and recent bike speed. "
                + "Edit thresholds to refine.\"}";
    }

    @Test
    void currentCtlComesFromTheNewestDayAlone() {
        String token = "rr-newest-ctl-token";
        int aid = seedAthlete(token, 990411L);
        int other = seedAthlete("rr-other-athlete-token", 990412L);
        try {
            seedHistory(aid, 20.0);        // newest day: 20.0 + 399 x 0.1 = 59.9
            seedHistory(other, 70.0);      // another athlete's fitness must not leak in

            Statistics stats = Athlete.getEntityManager().getEntityManagerFactory()
                    .unwrap(SessionFactory.class).getStatistics();
            boolean enabled = stats.isStatisticsEnabled();
            stats.setStatisticsEnabled(true);
            String body;
            long statements;
            long metricRows;
            try {
                stats.clear();
                body = given().header("Authorization", "Bearer " + token)
                        .when().get("/api/metrics/readiness")
                        .then().statusCode(200).extract().asString();
                statements = stats.getPrepareStatementCount();
                metricRows = stats.getEntityStatistics(MetricDaily.class.getName()).getLoadCount();
            } finally {
                stats.setStatisticsEnabled(enabled);
            }

            assertEquals(readinessBody("59.9"), body);
            // Token, newest metrics row, athlete, activities.
            assertEquals(4, statements);
            assertEquals(1, metricRows);
        } finally {
            removeAthlete(aid);
            removeAthlete(other);
        }
    }

    @Test
    void noMetricsHistoryGivesANullCurrentCtl() {
        String token = "rr-no-history-token";
        int aid = seedAthlete(token, 990413L);
        try {
            String body = given().header("Authorization", "Bearer " + token)
                    .when().get("/api/metrics/readiness")
                    .then().statusCode(200).extract().asString();
            assertEquals(readinessBody("null"), body);
        } finally {
            removeAthlete(aid);
        }
    }

    @Test
    void emptyCutoffsFallsBackToDefaults() {
        // Python `cutoffs or {default}`: an empty map is falsy → defaults, not an
        // NPE. (Latent — no route passes an empty map, but the parity contract.)
        Thresholds th = new Thresholds(null, null, null, null, 95.0);  // css_swim only
        Map<String, Object> out = RaceReadiness.raceReadiness(
                List.of(), th, null, new HashMap<>(), "70.3");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cutoffs = (List<Map<String, Object>>) out.get("cutoffs");
        assertEquals(4200, cutoffs.get(0).get("limit_s"));   // Swim default 70*60
    }

    private static Activity longRide(double speed, Integer indoor, Integer hasPowerMeter) {
        Activity a = new Activity();
        a.sport = "Bike";
        a.startDate = LocalDate.now().minusDays(5) + "T08:00:00";
        a.movingTime = 7200;
        a.distance = speed * 7200;
        a.avgSpeed = speed;
        a.indoor = indoor;
        a.hasPowerMeter = hasPowerMeter;
        return a;
    }

    @SuppressWarnings("unchecked")
    private static Object legSeconds(Map<String, Object> out, String leg) {
        Map<String, Object> l = (Map<String, Object>) ((Map<String, Object>) out.get("legs")).get(leg);
        return l == null ? null : l.get("seconds");
    }

    @Test
    void indoorSpeedIsLeftOutOfTheBikeProjection() {
        Thresholds th = new Thresholds(null, null, null, 300.0, 100.0);
        Object outdoorOnly = legSeconds(RaceReadiness.raceReadiness(
                List.of(longRide(8.0, 0, 1)), th, null, null, "70.3"), "bike");
        Object withIndoor = legSeconds(RaceReadiness.raceReadiness(
                List.of(longRide(8.0, null, 1), longRide(12.0, 1, 1)), th, null, null, "70.3"), "bike");
        assertEquals(outdoorOnly, withIndoor);
    }

    @Test
    void aFullIsPacedEasierThanAHalf() {
        Thresholds th = new Thresholds(null, null, null, 300.0, 100.0);
        Map<String, Object> half = RaceReadiness.raceReadiness(List.of(), th, null, null, "70.3");
        Map<String, Object> full = RaceReadiness.raceReadiness(List.of(), th, null, null, "140.6");
        double halfRun = ((Number) legSeconds(half, "run")).doubleValue();
        double fullRun = ((Number) legSeconds(full, "run")).doubleValue();
        assertEquals(2 * 1.20 / 1.10, fullRun / halfRun, 0.01);
    }

    // ── FTP intensity correction on the bike leg (bean m4vq) ──────────────────

    /** A qualifying long ride: >= 1 h, inside the 84-day window, with speed. */
    private static Activity ride(double avgSpeed, Double avgPower) {
        Activity a = new Activity();
        a.sport = "Bike";
        a.startDate = LocalDate.now().minusDays(10) + "T08:00:00";
        a.movingTime = 7200;
        a.avgSpeed = avgSpeed;
        a.avgPower = avgPower;
        return a;
    }

    private static Thresholds ftp(Double w) {
        return new Thresholds(w, null, null, null, null);
    }

    @Test
    void noFtpKeepsTheRawObservedMean() {
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(
                List.of(ride(8.0, 160.0), ride(6.0, null)), ftp(null), "70.3");
        assertEquals(7.0, s.speedMs(), 1e-9);          // plain mean of both
        assertEquals("measured_speed", s.basis());
    }

    @Test
    void ftpScalesObservedSpeedByTheCubeRootOfThePowerRatio() {
        // race power = 0.78 x 250 = 195 W against an observed 160 W.
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(
                List.of(ride(8.0, 160.0)), ftp(250.0), "70.3");
        assertEquals(8.0 * Math.cbrt(195.0 / 160.0), s.speedMs(), 1e-9);
        assertEquals("measured_speed_ftp_scaled", s.basis());
    }

    @Test
    void ridesRiddenHarderThanRacePaceScaleDown() {
        // Observed 220 W > race 195 W — the projection must slow down, not speed
        // up. Guards against an abs()/inverted-ratio slip.
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(
                List.of(ride(8.0, 220.0)), ftp(250.0), "70.3");
        assertEquals(8.0 * Math.cbrt(195.0 / 220.0), s.speedMs(), 1e-9);
        org.junit.jupiter.api.Assertions.assertTrue(s.speedMs() < 8.0);
    }

    @Test
    void powerlessRidesAreExcludedFromTheCorrection() {
        // The 6.0 m/s ride has no power, so pairing its speed with the 160 W mean
        // would invent a data point. Correction must come from the 8.0 ride alone.
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(
                List.of(ride(8.0, 160.0), ride(6.0, null)), ftp(250.0), "70.3");
        assertEquals(8.0 * Math.cbrt(195.0 / 160.0), s.speedMs(), 1e-9);
    }

    @Test
    void fullDistanceUsesTheLowerRaceIntensity() {
        // 140.6 is ridden at 0.70 x FTP, not 0.78.
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(
                List.of(ride(8.0, 160.0)), ftp(250.0), "140.6");
        assertEquals(8.0 * Math.cbrt(175.0 / 160.0), s.speedMs(), 1e-9);
    }

    @Test
    void absurdRatiosAreClampedNotBelieved() {
        // 0.78 x 400 = 312 W against 100 W observed → cbrt 1.46, clamped to 1.25.
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(
                List.of(ride(8.0, 100.0)), ftp(400.0), "70.3");
        assertEquals(10.0, s.speedMs(), 1e-9);
    }

    @Test
    void normalizedPowerIsIgnoredInFavourOfAverage() {
        // A variable interval ride: 160 W average, 220 W normalized. NP is a load
        // metric, not the mean mechanical power behind avg_speed — using it would
        // give cbrt(195/220) < 1 and slow the projection down, when the athlete
        // actually averaged 160 W and should speed up. Pin the direction.
        Activity a = ride(8.0, 160.0);
        a.weightedPower = 220.0;
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(List.of(a), ftp(250.0), "70.3");
        assertEquals(8.0 * Math.cbrt(195.0 / 160.0), s.speedMs(), 1e-9);
        org.junit.jupiter.api.Assertions.assertTrue(s.speedMs() > 8.0, "must scale UP, not down");
    }

    @Test
    void aRideWithOnlyNormalizedPowerSitsOutTheCorrection() {
        // No avg_power → no usable mean-power term, so this ride contributes to the
        // fallback mean only. Must NOT be silently corrected off its NP.
        Activity a = ride(8.0, null);
        a.weightedPower = 220.0;
        RaceReadiness.BikeSpeed s = RaceReadiness.recentBikeSpeed(List.of(a), ftp(250.0), "70.3");
        assertEquals(8.0, s.speedMs(), 1e-9);
        assertEquals("measured_speed", s.basis());
    }

    @Test
    void noQualifyingRidesIsNull() {
        Activity shortRide = ride(8.0, 200.0);
        shortRide.movingTime = 1800;                    // under the 1 h floor
        org.junit.jupiter.api.Assertions.assertNull(
                RaceReadiness.recentBikeSpeed(List.of(shortRide), ftp(250.0), "70.3"));
        org.junit.jupiter.api.Assertions.assertNull(
                RaceReadiness.recentBikeSpeed(List.of(), ftp(250.0), "70.3"));
    }

    @Test
    void bikeLegReportsItsBasis() {
        Map<String, Object> out = RaceReadiness.raceReadiness(
                List.of(ride(8.0, 160.0)), ftp(250.0), null, new HashMap<>(), "70.3");
        @SuppressWarnings("unchecked")
        Map<String, Object> legs = (Map<String, Object>) out.get("legs");
        @SuppressWarnings("unchecked")
        Map<String, Object> bike = (Map<String, Object>) legs.get("bike");
        assertEquals("measured_speed_ftp_scaled", bike.get("basis"));
        org.junit.jupiter.api.Assertions.assertTrue(
                ((String) out.get("note")).contains("78% of FTP"));
    }
}
