package com.quantlink.fin.telemetry;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ClickHouseIntegrationTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "QF_CLICKHOUSE_TEST", matches = "1")
    void writesToRealClickHouse() {
        ClickHouseTelemetrySink sink = new ClickHouseTelemetrySink(ClickHouseTelemetrySink.Config.fromEnv());
        Instant now = Instant.now();
        sink.writeAll(List.of(
            new TelemetryEvent.MarketDataTick(now, "au2612", 918.42, 1, 0, false,
                918.40, 1, 918.44, 1, "integration"),
            new TelemetryEvent.OrderEvent(now, 1, "TEST-001", "au2612", "BUY", "LIMIT",
                "FILLED", 918.42, 1, 1, "", "integration"),
            new TelemetryEvent.TradeEvent(now, "TR-1", 1, "au2612", "BUY", 918.42, 1, "integration"),
            new TelemetryEvent.StrategyMetric(now, "s1", "edge", 0.1, Map.of("test", "1")),
            new TelemetryEvent.GatewayHealth(now, "ctp-sim", "UP", 0, 0, "ok"),
            new TelemetryEvent.AccountSnapshot(now, "TEST-001", 1_000_000, 900_000, 100_000, 10),
            new TelemetryEvent.PositionSnapshot(now, "TEST-001", "au2612", 1, 0, 918.42)
        ));
        assertTrue(true);
    }
}
