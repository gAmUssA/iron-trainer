package io.gamov.irontrainer.dashboards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.metrics.MetricDaily;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InsightsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    /** 60 days of rows: CTL moves in a straight line, daily load is constant. */
    private static List<MetricDaily> rows(double ctlStart, double ctlEnd, double tss) {
        List<MetricDaily> out = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            MetricDaily m = new MetricDaily();
            m.date = TODAY.minusDays(59 - i).toString();
            m.ctl = ctlStart + (ctlEnd - ctlStart) * i / 59;
            m.tss = tss;
            out.add(m);
        }
        return out;
    }

    private static double raceDay(List<MetricDaily> rows, LocalDate race) {
        return ((Number) Insights.ctlTrajectory(rows, race, TODAY).get("race_day_projection")).doubleValue();
    }

    @Test
    void fallingFitnessNeverProjectsBelowZero() {
        double p = raceDay(rows(60, 20, 0), TODAY.plusDays(178));
        assertTrue(p >= 0 && p < 1, "was " + p);
    }

    @Test
    void risingFitnessLevelsOffAtTheDailyLoad() {
        double p = raceDay(rows(20, 50, 70), TODAY.plusDays(178));
        assertTrue(p > 69 && p <= 70, "was " + p);
    }

    @Test
    void projectionStartsAtTodaysFitness() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> pts = (List<Map<String, Object>>) Insights
                .ctlTrajectory(rows(20, 50, 70), TODAY.plusDays(28), TODAY).get("projection");
        assertEquals(50.0, pts.get(0).get("ctl"));
    }
}
