package com.quantlink.fin.runtime.engine;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.telemetry.InMemoryTelemetrySink;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RuntimeTelemetryTest {
    @Test
    void marketDataIsReportedToTelemetry() {
        InMemoryTelemetrySink telemetry = new InMemoryTelemetrySink();
        RuntimeEngine engine = new RuntimeEngine(new Portfolio(1_000_000), List.of(), List.of(),
            intent -> { }, telemetry);
        engine.onMarketData(new MarketDataMessage(
            "au2612", 1L, 918.42, 10, 5000,
            new double[]{918.40, 0, 0, 0, 0}, new int[]{3, 0, 0, 0, 0},
            new double[]{918.44, 0, 0, 0, 0}, new int[]{4, 0, 0, 0, 0}, false));

        assertEquals(1, telemetry.events().size());
        assertEquals("market_data_ticks", telemetry.events().get(0).table());
    }
}
