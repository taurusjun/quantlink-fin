package com.quantlink.fin.runner;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ControlPlaneClient {
    public record Tick(
        String instrumentId,
        double lastPrice,
        double bidPrice,
        double askPrice,
        int bidQty,
        int askQty,
        long timestampMs,
        String source
    ) {
    }

    public record Position(String instrumentId, int netQty, double avgPrice) {
    }

    private static final TypeReference<List<Tick>> TICKS = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() {
    };

    private final RunnerConfig config;
    private final ObjectMapper mapper = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build();

    public ControlPlaneClient(RunnerConfig config) {
        this.config = config;
    }

    public List<Tick> ticks() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/market/ticks");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("market ticks HTTP " + response.statusCode() + ": " + response.body());
        }
        return mapper.readValue(response.body(), TICKS);
    }

    public List<Position> positions() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/positions");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("positions HTTP " + response.statusCode() + ": " + response.body());
        }
        List<Map<String, Object>> rows = mapper.readValue(response.body(), ROWS);
        String accountId = config.accountId();
        return rows.stream()
            .filter(row -> accountId.equals(String.valueOf(row.get("account_id"))))
            .map(row -> new Position(
                String.valueOf(row.get("instrument_id")),
                number(row.get("long_qty")) - number(row.get("short_qty")),
                decimal(row.get("avg_price"))))
            .toList();
    }

    public Map<String, Object> submit(OrderIntent intent) throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("strategyId", intent.strategyId());
        body.put("orsId", config.orsId());
        body.put("accountId", config.accountId());
        body.put("instrumentId", intent.instrumentId());
        body.put("side", intent.side() == Side.BUY ? "B" : "S");
        body.put("price", intent.price());
        body.put("qty", intent.qty());
        body.put("offset", "OPEN");
        body.put("timeInForce", intent.timeInForce().name());
        body.put("signal", "runtime-runner");
        HttpResponse<String> response = post("/api/v1/strategy/orders",
            mapper.writeValueAsString(body));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("strategy order HTTP " + response.statusCode() + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    private static final TypeReference<Map<String, Object>> ROWS2 = new TypeReference<>() {
    };

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(config.controlPlaneUrl() + path))
            .timeout(Duration.ofSeconds(5))
            .GET();
        authorize(builder);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, String json) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(config.controlPlaneUrl() + path))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        authorize(builder);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private void authorize(HttpRequest.Builder builder) {
        if (config.controlPlanePassword().isEmpty()) {
            return;
        }
        String auth = config.controlPlaneUser() + ":" + config.controlPlanePassword();
        builder.header("Authorization", "Basic "
            + Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
    }

    private static int number(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static double decimal(Object value) {
        return value == null ? 0 : ((Number) value).doubleValue();
    }
}
