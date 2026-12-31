package io.gamov.irontrainer.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.activity.SessionHalves.Sample;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The compared part of a 95-minute recording is minutes 10 to 90, so it splits at minute 50. */
class SessionHalvesTest {

    private static final int LENGTH = 95 * 60;
    private static final int SPLIT = 50 * 60;

    /** One recording being built, a reading per second unless a test says otherwise. */
    private static final class Recording {
        final List<Sample> samples = new ArrayList<>();
        double t;
        double metres;

        Recording() {
            samples.add(new Sample(0, 120.0, 150.0, 0.0));
        }

        Recording go(int seconds, int every, Double hr, Double watts, double mps) {
            for (int i = 0; i < seconds; i += every) {
                t += every;
                metres += mps * every;
                samples.add(new Sample(t, hr, watts, metres));
            }
            return this;
        }

        Recording run(int seconds, double hr, double mps) {
            return go(seconds, 1, hr, null, mps);
        }

        Recording ride(int seconds, double hr, double watts) {
            return go(seconds, 1, hr, watts, 8);
        }

        Recording gap(int seconds, double moved) {
            t += seconds;
            metres += moved;
            return this;
        }

        SessionHalves measure(String sport) {
            return SessionHalves.measure(sport, samples, true);
        }
    }

    private static Recording steadyRun() {
        return new Recording().run(SPLIT, 140, 3).run(LENGTH - SPLIT, 147, 3);
    }

    private static double drift(SessionHalves h) {
        assertNull(h.reason());
        return SessionHalves.driftPct(h.hrFirst(), h.hrSecond(), h.outputFirst(), h.outputSecond());
    }

    @Test
    void sameSpeedAtAHigherHeartRateIsDrift() {
        SessionHalves h = steadyRun().measure("Run");
        assertEquals(LENGTH, h.movingS());
        assertEquals(140, h.hrFirst(), 1e-9);
        assertEquals(147, h.hrSecond(), 1e-9);
        assertEquals(3, h.outputFirst(), 1e-6);
        assertEquals(4.76, drift(h), 0.01);
    }

    @Test
    void lessPowerAtTheSameHeartRateIsTheSameKindOfDrift() {
        assertEquals(5.0, drift(new Recording().ride(SPLIT, 140, 200).ride(LENGTH - SPLIT, 140, 190)
                .measure("Bike")), 0.01);
    }

    @Test
    void heartRateThatRisesWithTheEffortIsNotDrift() {
        assertEquals(0, drift(new Recording().ride(SPLIT, 140, 200).ride(LENGTH - SPLIT, 147, 210)
                .measure("Bike")), 0.01);
    }

    @Test
    void warmUpAndCoolDownAreLeftOut() {
        SessionHalves h = new Recording().run(600, 90, 2).run(80 * 60, 140, 3).run(300, 110, 2).measure("Run");
        assertEquals(140, h.hrFirst(), 1);
        assertEquals(140, h.hrSecond(), 1);
        assertEquals(0, drift(h), 0.5);
    }

    @Test
    void halvesAtDifferentEffortAreNotCompared() {
        assertEquals("uneven_effort", new Recording().ride(SPLIT, 140, 200).ride(LENGTH - SPLIT, 155, 225)
                .measure("Bike").reason());
        assertNull(new Recording().ride(SPLIT, 140, 200).ride(LENGTH - SPLIT, 155, 219).measure("Bike").reason());
    }

    @Test
    void aPauseDoesNotMoveTheSplitOrTheAverages() {
        SessionHalves off = new Recording().run(SPLIT, 140, 3).gap(300, 2).run(LENGTH - SPLIT, 147, 3).measure("Run");
        assertEquals(LENGTH, off.movingS(), 1);
        assertEquals(4.76, drift(off), 0.05);

        // The watch keeps recording while the runner stands still.
        SessionHalves on = new Recording().run(SPLIT, 140, 3).run(300, 100, 0).run(LENGTH - SPLIT, 147, 3).measure("Run");
        assertEquals(LENGTH, on.movingS(), 1);
        assertEquals(4.76, drift(on), 0.05);
    }

    @Test
    void manyShortStopsInOneHalfDoNotLookLikeDrift() {
        Recording lights = new Recording().run(SPLIT, 140, 3);
        for (int i = 0; i < 15; i++) {
            lights.run(170, 140, 3).run(20, 140, 0);
        }
        SessionHalves h = lights.run(LENGTH - SPLIT - 15 * 170, 140, 3).measure("Run");
        assertEquals(LENGTH, h.movingS(), 1);
        assertEquals(0, drift(h), 0.05);
    }

    @Test
    void aJumpInPositionIsNotSpeed() {
        assertEquals(4.76, drift(new Recording().run(SPLIT, 140, 3).run(1, 147, 500)
                .run(LENGTH - SPLIT - 1, 147, 3).measure("Run")), 0.05);
    }

    @Test
    void longPausesLetHeartRateRecoverSoTheHalvesAreNotCompared() {
        assertEquals("long_pauses", new Recording().run(SPLIT, 140, 3).gap(500, 0).run(LENGTH - SPLIT, 147, 3)
                .measure("Run").reason());
        // A pause in the warm-up is outside the compared part.
        assertNull(new Recording().run(300, 120, 3).gap(900, 0).run(LENGTH - 300, 140, 3).measure("Run").reason());
    }

    @Test
    void lostDataCountsAsMissingAndNotAsAPause() {
        // The distance goes on during the gap: 10 of the second half's 40 minutes are missing.
        SessionHalves h = new Recording().run(SPLIT, 140, 3).gap(600, 1800).run(LENGTH - SPLIT - 600, 147, 3)
                .measure("Run");
        assertEquals(LENGTH, h.movingS());
        assertEquals("recording_gaps", h.reason());
        assertNull(h.hrFirst());

        assertNull(new Recording().run(SPLIT, 140, 3).gap(120, 360).run(LENGTH - SPLIT - 120, 147, 3)
                .measure("Run").reason());
    }

    @Test
    void eachHalfNeedsHeartRateForNineTenthsOfItsTime() {
        assertEquals("recording_gaps", new Recording().run(SPLIT, 140, 3).go(300, 1, null, null, 3)
                .run(LENGTH - SPLIT - 300, 147, 3).measure("Run").reason());
        assertNull(new Recording().run(SPLIT, 140, 3).go(200, 1, null, null, 3)
                .run(LENGTH - SPLIT - 200, 147, 3).measure("Run").reason());
    }

    @Test
    void whatWasNeverRecordedIsNamed() {
        assertEquals("no_hr_data", new Recording().go(LENGTH, 1, null, 200.0, 8).measure("Bike").reason());
        assertEquals("no_hr_data", new Recording().run(LENGTH, 0, 3).measure("Run").reason());
        assertEquals("no_power_data", new Recording().go(LENGTH, 1, 140.0, null, 8).measure("Bike").reason());
        List<Sample> noDistance = steadyRun().samples.stream()
                .map(s -> new Sample(s.seconds(), s.hr(), null, null)).toList();
        assertEquals("no_pace_data", SessionHalves.measure("Run", noDistance, true).reason());
        assertEquals("indoor_pace", SessionHalves.measure("Run", steadyRun().samples, false).reason());
        assertEquals("recording_gaps", SessionHalves.measure("Run", List.of(), true).reason());
        assertEquals("recording_gaps", new Recording().run(54 * 60, 140, 3).measure("Run").reason());
    }

    @Test
    void repeatedAndBackwardReadingsChangeNothing() {
        SessionHalves clean = steadyRun().measure("Run");
        List<Sample> messy = new ArrayList<>();
        for (Sample s : steadyRun().samples) {
            // One reading split over two records with the same time, then a stale one.
            messy.add(new Sample(s.seconds(), s.hr(), null, null));
            messy.add(new Sample(s.seconds(), 200.0, null, s.metres()));
            messy.add(new Sample(s.seconds() - 5, 200.0, null, 0.0));
        }
        assertEquals(clean, SessionHalves.measure("Run", messy, true));
    }

    @Test
    void sparseReadingsAndLateDistanceUpdatesAreUsable() {
        assertEquals(4.76, drift(new Recording().go(SPLIT, 6, 140.0, null, 3).go(LENGTH - SPLIT, 6, 147.0, null, 3)
                .measure("Run")), 0.05);

        List<Sample> stepped = steadyRun().samples.stream().map(s -> new Sample(s.seconds(), s.hr(), null,
                Math.floor(s.seconds() / 5) * 15)).toList();
        SessionHalves h = SessionHalves.measure("Run", stepped, true);
        assertEquals(LENGTH, h.movingS(), 1);
        assertEquals(4.76, drift(h), 0.1);
    }

    @Test
    void anIndoorRideWithoutDistanceUsesItsPower() {
        List<Sample> trainer = new Recording().ride(SPLIT, 140, 200).ride(LENGTH - SPLIT, 147, 200).samples.stream()
                .map(s -> new Sample(s.seconds(), s.hr(), s.watts(), 0.0)).toList();
        assertEquals(4.76, drift(SessionHalves.measure("Bike", trainer, false)), 0.05);
    }

    @Test
    void valuesThatAreNotNumbersAreMissing() {
        assertEquals("no_hr_data", new Recording().run(LENGTH, Double.NaN, 3).measure("Run").reason());
        assertEquals("no_power_data", new Recording().ride(LENGTH, 140, Double.POSITIVE_INFINITY).measure("Bike").reason());
    }

    @Test
    void onlyLongRunsAndRidesQualify() {
        assertTrue(SessionHalves.isLong("Run", 4500));
        assertFalse(SessionHalves.isLong("Run", 4499));
        assertTrue(SessionHalves.isLong("Bike", 7200.0));
        assertFalse(SessionHalves.isLong("Bike", 7199));
        assertFalse(SessionHalves.isLong("Swim", 9000));
        assertFalse(SessionHalves.isLong("Run", null));
    }
}
