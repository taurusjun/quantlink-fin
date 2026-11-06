package com.quantlink.fin.telemetry;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertEngineTest {
    @Test
    void firesAfterConsecutiveBreachesAndRecovers() {
        AlertEngine engine = new AlertEngine()
            .add(new AlertEngine.Rule("latency-p99", 100, 3, 2, true));
        Instant now = Instant.parse("2026-11-06T09:00:00Z");

        assertFalse(engine.onMetric("latency-p99", 120, now).changed());
        assertFalse(engine.onMetric("latency-p99", 130, now).changed());
        AlertEngine.Alert fired = engine.onMetric("latency-p99", 140, now);
        assertTrue(fired.changed());
        assertEquals(AlertEngine.State.FIRING, fired.state());
        assertEquals(AlertEngine.State.FIRING, engine.state("latency-p99"));

        assertFalse(engine.onMetric("latency-p99", 90, now).changed());
        AlertEngine.Alert recovered = engine.onMetric("latency-p99", 80, now);
        assertTrue(recovered.changed());
        assertEquals(AlertEngine.State.OK, recovered.state());
    }

    @Test
    void belowThresholdRuleWorks() {
        AlertEngine engine = new AlertEngine()
            .add(new AlertEngine.Rule("available", 10_000, 1, 1, false));
        AlertEngine.Alert alert = engine.onMetric("available", 9_000, Instant.now());
        assertEquals(AlertEngine.State.FIRING, alert.state());
    }
}
