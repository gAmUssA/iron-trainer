package io.gamov.irontrainer.coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.coverage.SourceCoverage.Run;
import io.gamov.irontrainer.coverage.SourceCoverage.Window;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SourceCoverageTest {

    private static final LocalDate FROM = LocalDate.parse("2026-07-01");
    private static final LocalDate TODAY = LocalDate.parse("2026-07-10");

    private static LocalDate july(int day) {
        return LocalDate.of(2026, 7, day);
    }

    @Test
    void separatesAnEmptyDayThatWasReadFromOneNobodyAskedFor() {
        List<Run> runs = SourceCoverage.runs(FROM, TODAY, july(3),
                Map.of(july(3), List.of(), july(4), List.of(), july(6), List.of("sleep")),
                d -> d.isBefore(july(8)));

        assertEquals(List.of(
                new Run(july(1), july(2), "before_start", List.of()),
                new Run(july(3), july(4), "recorded", List.of()),
                new Run(july(5), july(5), "none", List.of()),
                new Run(july(6), july(6), "partial", List.of("sleep")),
                new Run(july(7), july(7), "none", List.of()),
                new Run(july(8), july(9), "unchecked", List.of()),
                new Run(july(10), july(10), "today", List.of())), runs);
        assertEquals(Map.of("recorded", 2, "partial", 1, "none", 2, "unchecked", 2), SourceCoverage.counts(runs));
    }

    @Test
    void todayIsNeverJudgedEvenWithData() {
        List<Run> runs = SourceCoverage.runs(TODAY, TODAY, FROM, Map.of(TODAY, List.of("strain")), d -> true);
        assertEquals(List.of(new Run(TODAY, TODAY, "today", List.of())), runs);
    }

    @Test
    void aSourceWithoutAnyDataHasNoGaps() {
        List<Run> runs = SourceCoverage.runs(FROM, TODAY, null, Map.of(), d -> true);
        assertEquals("before_start", runs.getFirst().state());
        assertEquals(Map.of("recorded", 0, "partial", 0, "none", 0, "unchecked", 0), SourceCoverage.counts(runs));
    }

    @Test
    void partialDaysWithDifferentMissingPartsStayApart() {
        List<Run> runs = SourceCoverage.runs(FROM, july(4), FROM,
                Map.of(july(1), List.of("sleep"), july(2), List.of("strain"), july(3), List.of("strain")), d -> true);
        assertEquals(List.of(1, 2, 1), runs.stream().map(Run::days).toList());
    }

    @Test
    void aSyncWindowExcludesTheDayItRan() {
        Window w = new Window(july(2), july(5));
        assertFalse(w.covers(july(1)));
        assertTrue(w.covers(july(2)));
        assertTrue(w.covers(july(4)));
        assertFalse(w.covers(july(5)));
    }

    @Test
    void readsStoredTimestampsWithAndWithoutAnOffset() {
        Instant expected = Instant.parse("2026-07-01T10:00:00Z");
        assertEquals(expected, SourceCoverage.instant("2026-07-01T10:00:00.000000+00:00"));
        assertEquals(expected, SourceCoverage.instant("2026-07-01 10:00:00"));
        assertNull(SourceCoverage.instant("yesterday"));
        assertNull(SourceCoverage.instant(null));
    }
}
