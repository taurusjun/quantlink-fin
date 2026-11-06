package com.quantlink.fin.telemetry;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncTelemetrySinkTest {
    @Test
    void flushesQueuedEventsOnClose() {
        InMemoryTelemetrySink memory = new InMemoryTelemetrySink();
        AsyncTelemetrySink async = new AsyncTelemetrySink(memory, 1024, 64);
        for (int i = 0; i < 200; i++) {
            async.write(new TelemetryEvent.StrategyMetric(Instant.now(), "s", "m", i, java.util.Map.of()));
        }
        async.close();
        assertEquals(0, async.dropped());
        assertEquals(200, memory.events().size());
    }
}
