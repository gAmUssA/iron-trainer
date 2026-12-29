package io.gamov.irontrainer.intensity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.intensity.IntensityDistribution.Band;
import io.gamov.irontrainer.intensity.IntensityDistribution.Session;
import io.gamov.irontrainer.intensity.IntensityDistribution.Week;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IntensityDistributionTest {

    /** A Tuesday. The last three full weeks start on 2026-06-22, 06-29 and 07-06. */
    static final LocalDate TODAY = LocalDate.of(2026, 7, 14);
    static final double EASY = 0.70;
    static final double MODERATE = 0.90;
    static final double HARD = 1.00;

    @ParameterizedTest
    @CsvSource({
        "Bike, power, 0.849, EASY", "Bike, power, 0.85, MODERATE",
        "Bike, power, 0.949, MODERATE", "Bike, power, 0.95, HARD",
        "Run, pace, 0.889, EASY", "Run, pace, 0.89, MODERATE",
        "Run, pace, 0.959, MODERATE", "Run, pace, 0.96, HARD",
        "Swim, pace, 0.949, EASY", "Swim, pace, 0.95, MODERATE",
        "Swim, pace, 0.979, MODERATE", "Swim, pace, 0.98, HARD",
        "Run, hr, 0.899, EASY", "Bike, hr, 0.90, MODERATE",
        "Swim, hr, 0.939, MODERATE", "Run, hr, 0.94, HARD"})
    void eachScaleHasItsOwnCuts(String sport, String method, double intensity, Band expected) {
        assertEquals(expected, IntensityDistribution.classify(new Session("2026-07-06", sport, intensity, method)));
    }

    @ParameterizedTest
    @CsvSource({
        "0.70, duration", "0.90, power_estimated", "0.0, none", "0.90,", ", power", "0.0, power", "NaN, power",
        "0.90, something_new"})
    void guessedOrMissingIntensityIsUnclassified(Double intensity, String method) {
        assertEquals(Band.UNCLASSIFIED,
                IntensityDistribution.classify(new Session("2026-07-06", "Bike", intensity, method)));
    }

    @Test
    void weeksAreConsecutiveMondaysAndOnlyTheLastIsInProgress() {
        List<Session> s = new ArrayList<>();
        s.addAll(sessions("2026-07-05T23:59:59Z", EASY, 1));  // Sunday
        s.addAll(sessions("2026-07-06T00:00:00Z", EASY, 2));  // Monday
        s.addAll(sessions("2026-07-14T06:00:00Z", HARD, 1));
        List<Week> weeks = IntensityDistribution.weekly(s, TODAY, 3);

        assertEquals(List.of("2026-06-29", "2026-07-06", "2026-07-13"),
                weeks.stream().map(Week::weekStart).toList());
        assertEquals(List.of(false, false, true), weeks.stream().map(Week::inProgress).toList());
        assertEquals(List.of(1, 2, 0), weeks.stream().map(Week::easy).toList());
        assertEquals(1, weeks.get(2).hard());
    }

    @Test
    void sharesCountOnlyClassifiedSessions() {
        List<Session> s = new ArrayList<>(sessions("2026-07-06", EASY, 4));
        s.addAll(sessions("2026-07-07", MODERATE, 1));
        s.addAll(sessions("2026-07-08", HARD, 1));
        s.add(new Session("2026-07-09", "Run", 0.70, "duration"));
        Week w = lastFullWeek(s);

        assertEquals("ok", w.status());
        assertEquals(1, w.unclassified());
        assertEquals(66.7, w.easyPct());
        assertEquals(16.7, w.moderatePct());
        assertEquals(16.7, w.hardPct());
    }

    @Test
    void aWeekWithoutEnoughDataHasCountsButNoShares() {
        Week two = lastFullWeek(sessions("2026-07-06", EASY, 2));
        assertEquals("insufficient_data", two.status());
        assertEquals(2, two.easy());
        assertNull(two.easyPct());
        assertNull(two.moderatePct());
        assertNull(two.hardPct());

        assertEquals("ok", lastFullWeek(withUnclassified(4, 2)).status());
        assertEquals("insufficient_data", lastFullWeek(withUnclassified(4, 3)).status());
        assertEquals("no_sessions", lastFullWeek(List.of()).status());
    }

    @Test
    void otherSportsBadDatesAndFutureSessionsAreIgnored() {
        List<Session> s = new ArrayList<>();
        s.add(new Session("2026-07-06", "Other", 0.95, "hr"));
        s.add(new Session("2026-07-06", null, 0.95, "hr"));
        s.add(new Session("not a date", "Run", 0.95, "hr"));
        s.add(new Session(null, "Run", 0.95, "hr"));
        s.add(new Session("2026-07-15", "Run", 0.95, "hr"));
        for (Week w : IntensityDistribution.weekly(s, TODAY, 2)) assertEquals("no_sessions", w.status());
    }

    @Test
    void threeMiddleHeavyWeeksGiveAReasonWithTheCounts() {
        String reason = IntensityDistribution.middleHeavyReason(middleHeavyWeeks(), TODAY);
        assertNotNull(reason);
        assertTrue(reason.contains("6 of 15 sessions were moderate and 9 were easy"), reason);
        assertFalse(reason.contains("\u2014"));
    }

    @Test
    void oneWeekBelowTheShareEndsTheRun() {
        List<Session> s = new ArrayList<>(middleHeavyWeeks());
        s.addAll(sessions("2026-06-30", EASY, 1));  // 2 of 6 is 33%
        assertNull(IntensityDistribution.middleHeavyReason(s, TODAY));
    }

    @Test
    void hardWeeksAreNotMiddleHeavy() {
        List<Session> s = new ArrayList<>();
        for (String monday : List.of("2026-06-22", "2026-06-29", "2026-07-06")) {
            s.addAll(sessions(monday, EASY, 1));
            s.addAll(sessions(monday, HARD, 4));
        }
        assertNull(IntensityDistribution.middleHeavyReason(s, TODAY));
    }

    @Test
    void aWeekWithMissingDataMakesNoClaim() {
        List<Session> s = new ArrayList<>(middleHeavyWeeks());
        for (int i = 0; i < 3; i++) s.add(new Session("2026-06-30", "Run", 0.70, "duration"));
        assertNull(IntensityDistribution.middleHeavyReason(s, TODAY));
        assertNull(IntensityDistribution.middleHeavyReason(List.of(), TODAY));
    }

    @Test
    void theCurrentWeekNeitherStartsNorEndsTheRun() {
        List<Session> easyNow = new ArrayList<>(middleHeavyWeeks());
        easyNow.addAll(sessions("2026-07-13", EASY, 5));
        assertNotNull(IntensityDistribution.middleHeavyReason(easyNow, TODAY));

        List<Session> onlyTwoFull = new ArrayList<>(middleHeavyWeeks().stream()
                .filter(x -> !x.startDate().startsWith("2026-06-22")).toList());
        onlyTwoFull.addAll(sessions("2026-07-13", MODERATE, 5));
        assertNull(IntensityDistribution.middleHeavyReason(onlyTwoFull, TODAY));
    }

    /** Two moderate and three easy sessions, exactly 40%, in each of the last three full weeks. */
    private static List<Session> middleHeavyWeeks() {
        List<Session> s = new ArrayList<>();
        for (String monday : List.of("2026-06-22", "2026-06-29", "2026-07-06")) {
            s.addAll(sessions(monday, MODERATE, 2));
            s.addAll(sessions(monday, EASY, 3));
        }
        return s;
    }

    private static List<Session> withUnclassified(int classified, int unclassified) {
        List<Session> s = new ArrayList<>(sessions("2026-07-06", EASY, classified));
        for (int i = 0; i < unclassified; i++) s.add(new Session("2026-07-06", "Bike", null, null));
        return s;
    }

    private static List<Session> sessions(String start, double intensity, int n) {
        List<Session> s = new ArrayList<>();
        for (int i = 0; i < n; i++) s.add(new Session(start, "Bike", intensity, "power"));
        return s;
    }

    private static Week lastFullWeek(List<Session> s) {
        return IntensityDistribution.weekly(s, TODAY, 2).get(0);
    }
}
