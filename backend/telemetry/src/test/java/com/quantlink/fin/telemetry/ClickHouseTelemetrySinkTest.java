package com.quantlink.fin.telemetry;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClickHouseTelemetrySinkTest {
    @Test
    void postsJsonEachRowToClickHouseHttp() throws Exception {
        List<String[]> captured = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            captured.add(new String[]{exchange.getRequestURI().getQuery(), body});
            byte[] response = "Ok.".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            ClickHouseTelemetrySink sink = new ClickHouseTelemetrySink(new ClickHouseTelemetrySink.Config(
                "127.0.0.1", port, "quantlink_fin_test_sink", "default", "", Duration.ofSeconds(2)));
            sink.write(new TelemetryEvent.MarketDataTick(
                Instant.parse("2026-11-06T09:00:00Z"), "au2612", 918.42, 10, 5000,
                false, 918.40, 3, 918.44, 4, "test"));
            sink.writeAll(List.of(
                new TelemetryEvent.StrategyMetric(Instant.parse("2026-11-06T09:00:00Z"),
                    "opt-1", "edge", 0.12, Map.of("venue", "SHFE"))));

            assertEquals(2, captured.size());
            assertTrue(captured.get(0)[0].contains("market_data_ticks"));
            assertTrue(captured.get(0)[1].contains("\"instrument_id\":\"au2612\""));
            assertTrue(captured.get(0)[1].contains("\"synthetic\":0"));
            assertTrue(captured.get(1)[0].contains("strategy_metrics"));
            assertTrue(captured.get(1)[1].contains("\"tags\":{\"venue\":\"SHFE\"}"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsMissingOrUnsafeDatabaseAndUser() {
        assertThrows(IllegalArgumentException.class, () -> new ClickHouseTelemetrySink.Config(
            "127.0.0.1", 8123, "", "default", "", Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ClickHouseTelemetrySink.Config(
            "127.0.0.1", 8123, "quantlink_fin", "default", "", Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ClickHouseTelemetrySink.Config(
            "127.0.0.1", 8123, "quantlink_fin_test_sink", "", "", Duration.ofSeconds(1)));
    }
}
