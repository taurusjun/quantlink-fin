package com.quantlink.fin.indicator.slice;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndicatorRuntimeTest {
    @Test
    void registersLoadsCatalogAcksAndPublishesValue() throws Exception {
        AtomicInteger acks = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/indicators/engines/register", exchange ->
            reply(exchange, 200, "{\"engineId\":\"engine-1\",\"replayStreamId\":9001}"));
        server.createContext("/api/v1/indicators/engines/engine-1/heartbeat", exchange ->
            reply(exchange, 200, "{\"engineId\":\"engine-1\",\"status\":\"ACTIVE\"}"));
        server.createContext("/api/v1/indicators/lease/acquire", exchange ->
            reply(exchange, 200, "{\"tokenEpoch\":1,\"fencingToken\":1}"));
        server.createContext("/api/v1/indicators/lease/SIMNOW/release", exchange ->
            reply(exchange, 200, "{\"released\":true}"));
        server.createContext("/api/v1/indicators", exchange -> {
            if (exchange.getRequestURI().getPath().equals("/api/v1/indicators")) {
                reply(exchange, 200, "[" + catalogRow() + "]");
            } else {
                reply(exchange, 404, "{}");
            }
        });
        server.createContext("/api/v1/indicators/catalog/SIMNOW/delta", exchange ->
            reply(exchange, 200, "[{\"id\":1,\"catalog_version\":1,"
                + "\"catalog_epoch\":\"epoch-1\",\"payload_sha256\":\""
                + "a".repeat(64) + "\"}]"));
        server.createContext("/api/v1/indicators/ack", exchange -> {
            acks.incrementAndGet();
            reply(exchange, 200, "{\"status\":\"APPLIED\"}");
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            ControlPlaneIndicatorClient client =
                new ControlPlaneIndicatorClient(base, "u", "p");
            InMemoryArchive archive = new InMemoryArchive(1, 1001);
            RemoteLeaseAuthority authority = new RemoteLeaseAuthority(
                client, "SIMNOW", "agent-1", 60);
            ValueStore values = new ValueStore(authority);
            IndicatorRuntime runtime = new IndicatorRuntime(archive, values, client,
                "SIMNOW", "engine-1", "agent-1", 60);
            MarketDataFeed feed = new MarketDataFeed() {
                @Override
                public void subscribe(java.util.function.Consumer<MarketEvent> sink) {
                    sink.accept(new MarketEvent("SIMNOW", "SHFE", "au2612", 1, 1,
                        0, 10, 1_700_000_000_000L, 100));
                }

                @Override
                public void close() {
                }
            };
            runtime.start(feed);
            System.out.println("SNAPSHOT=" + runtime.snapshot());
            System.out.println("VALUES=" + values.values());
            assertEquals(2, acks.get());
            assertTrue(values.get("ik1_test") != null);
            runtime.close();
        } finally {
            server.stop(0);
        }
    }

    private static String catalogRow() {
        String spec = "{\\\"counterpartyId\\\":\\\"SIMNOW\\\",\\\"exchange\\\":\\\"SHFE\\\","
            + "\\\"instrumentId\\\":\\\"au2612\\\",\\\"operatorCode\\\":\\\"EMA\\\","
            + "\\\"operatorVersion\\\":1,\\\"params\\\":{\\\"period\\\":3},"
            + "\\\"timeframe\\\":\\\"1m\\\"}";
        return "{\"indicator_id\":\"ik1_test\",\"counterparty_id\":\"SIMNOW\","
            + "\"timeframe\":\"1m\",\"spec_json\":\"" + spec + "\"}";
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
