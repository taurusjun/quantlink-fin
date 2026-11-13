package com.quantlink.fin.indicator.slice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/** Minimal HTTP client for the T-059 control-plane catalog/lease/ACK API. */
public final class ControlPlaneIndicatorClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5)).build();
    private final String baseUrl;
    private final String authorization;

    public ControlPlaneIndicatorClient(String baseUrl, String user, String password) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(
            (user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    public JsonNode register(String engineId, String counterpartyId, String agentId) {
        return post("/api/v1/indicators/engines/register",
            Map.of("engineId", engineId, "counterpartyId", counterpartyId, "agentId", agentId));
    }

    public JsonNode catalog(String counterpartyId) {
        return get("/api/v1/indicators?counterpartyId=" + url(counterpartyId));
    }

    public JsonNode delta(String counterpartyId, long fromVersion) {
        return get("/api/v1/indicators/catalog/" + url(counterpartyId)
            + "/delta?fromVersion=" + fromVersion);
    }

    public JsonNode acquireLease(String counterpartyId, String engineId, String agentId,
                                 long ttlSeconds) {
        return post("/api/v1/indicators/lease/acquire", Map.of(
            "counterpartyId", counterpartyId, "engineId", engineId,
            "agentId", agentId, "ttlSeconds", ttlSeconds));
    }

    public JsonNode renewLease(String counterpartyId, String engineId, long fencingToken,
                               long ttlSeconds) {
        return post("/api/v1/indicators/lease/" + url(counterpartyId)
            + "/renew?engineId=" + url(engineId) + "&fencingToken=" + fencingToken
            + "&ttlSeconds=" + ttlSeconds, Map.of());
    }

    public JsonNode releaseLease(String counterpartyId, String engineId, long fencingToken) {
        return post("/api/v1/indicators/lease/" + url(counterpartyId)
            + "/release?engineId=" + url(engineId) + "&fencingToken=" + fencingToken, Map.of());
    }

    public JsonNode ack(String engineId, String counterpartyId, String requestId,
                        long deltaId, String epoch, long version, String status,
                        String checksum, String operatorSetHash) {
        return post("/api/v1/indicators/ack", Map.of(
            "engineId", engineId, "counterpartyId", counterpartyId, "requestId", requestId,
            "targetType", "DELTA", "deltaId", deltaId, "catalogEpoch", epoch,
            "catalogVersion", version, "status", status,
            "appliedChecksum", checksum == null ? "" : checksum,
            "operatorSetHash", operatorSetHash == null ? "" : operatorSetHash));
    }

    public JsonNode publishValue(String engineId, String counterpartyId, String indicatorId,
                                 double value, long eventAsOfMillis, long seq,
                                 long tokenEpoch, long fencingToken) {
        return post("/api/v1/indicators/values", Map.of(
            "engineId", engineId, "counterpartyId", counterpartyId,
            "indicatorId", indicatorId, "value", value,
            "eventAsOfMillis", eventAsOfMillis, "seq", seq,
            "tokenEpoch", tokenEpoch, "fencingToken", fencingToken,
            "status", "OK"));
    }

    public JsonNode heartbeat(String engineId) {
        return post("/api/v1/indicators/engines/" + url(engineId) + "/heartbeat", Map.of());
    }

    private JsonNode get(String path) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Authorization", authorization).GET().build());
    }

    private JsonNode post(String path, Object body) {
        try {
            String json = MAPPER.writeValueAsString(body);
            return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build());
        } catch (Exception ex) {
            throw new IllegalStateException("control-plane request failed", ex);
        }
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request,
                HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("control-plane HTTP "
                    + response.statusCode() + ": " + response.body());
            }
            return MAPPER.readTree(response.body());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("control-plane request interrupted", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("control-plane request failed", ex);
        }
    }

    private static String url(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
