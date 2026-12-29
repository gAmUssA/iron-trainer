package io.gamov.irontrainer.export;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gamov.irontrainer.plan.PlannedWorkout;
import org.junit.jupiter.api.Test;

class ZwoBrickExportTest {

    @Test
    void brickZwoKeepsTheBikePowerStepsAndDropsTheRun() {
        PlannedWorkout w = new PlannedWorkout();
        w.sport = "Brick";
        w.title = "Race-simulation brick";
        w.structureJson = "["
                + "{\"type\":\"warmup\",\"duration_s\":600,\"target\":{\"type\":\"power\",\"unit\":\"W\",\"low\":160,\"high\":180}},"
                + "{\"type\":\"steady\",\"duration_s\":3600,\"target\":{\"type\":\"power\",\"unit\":\"W\",\"low\":190,\"high\":210}},"
                + "{\"type\":\"rest\",\"duration_s\":120,\"target\":{\"type\":\"open\",\"unit\":\"\",\"low\":null,\"high\":null}},"
                + "{\"type\":\"steady\",\"duration_s\":1800,\"target\":{\"type\":\"pace\",\"unit\":\"sec_per_km\",\"low\":318,\"high\":330}}"
                + "]";

        String zwo = new ZwoExport().workoutZwo(w, 250.0);
        assertTrue(zwo.contains("Duration=\"3600\""), zwo);
        assertFalse(zwo.contains("Duration=\"1800\""), zwo);
        assertFalse(zwo.contains("Duration=\"120\""), zwo);
    }
}
