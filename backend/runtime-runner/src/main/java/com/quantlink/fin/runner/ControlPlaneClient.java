package com.quantlink.fin.runner;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.Instant;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.strategy.FuturesPairStrategy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ControlPlaneClient {
    private static final Logger log = LoggerFactory.getLogger(ControlPlaneClient.class);

    public record Tick(
        String instrumentId,
        double lastPrice,
        double bidPrice,
        double askPrice,
        int bidQty,
        int askQty,
        long timestampMs,
        String source,
        double[] bidPrices,
        int[] bidQtys,
        double[] askPrices,
        int[] askQtys
    ) {
        public Tick(String instrumentId, double lastPrice, double bidPrice, double askPrice,
                    int bidQty, int askQty, long timestampMs, String source) {
            this(instrumentId, lastPrice, bidPrice, askPrice, bidQty, askQty,
                timestampMs, source, new double[]{bidPrice}, new int[]{bidQty},
                new double[]{askPrice}, new int[]{askQty});
        }

        public Tick {
            if (bidPrices == null || bidPrices.length == 0) bidPrices = new double[]{bidPrice};
            if (bidQtys == null || bidQtys.length == 0) bidQtys = new int[]{bidQty};
            if (askPrices == null || askPrices.length == 0) askPrices = new double[]{askPrice};
            if (askQtys == null || askQtys.length == 0) askQtys = new int[]{askQty};
            bidPrices = bidPrices.clone();
            bidQtys = bidQtys.clone();
            askPrices = askPrices.clone();
            askQtys = askQtys.clone();
        }

        public double bidPrice(int level) {
            return level >= 0 && level < bidPrices.length ? bidPrices[level] : 0;
        }

        public double askPrice(int level) {
            return level >= 0 && level < askPrices.length ? askPrices[level] : 0;
        }
    }

    public record Position(String instrumentId, int netQty, double avgPrice) {
    }

    private static final TypeReference<List<Tick>> TICKS = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() {
    };

    public record DeploymentState(String status, long deploymentId, long generation) {
    }

    public record ClientOrderIdBlock(long base, long size) {
    }

    private final RunnerConfig config;
    private volatile String accountId;
    private final ObjectMapper mapper = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build();

    public ControlPlaneClient(RunnerConfig config) {
        this.config = config;
    }

    public List<Tick> ticks() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/market/ticks/all");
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
        String account = accountId();
        if (account == null) {
            return List.of();
        }
        return rows.stream()
            .filter(row -> account.equals(String.valueOf(row.get("account_id"))))
            .map(row -> new Position(
                String.valueOf(row.get("instrument_id")),
                number(row.get("long_qty")) - number(row.get("short_qty")),
                decimal(row.get("avg_price"))))
            .toList();
    }

    /**
     * Account/venue truth snapshot (account positions, not the strategy-ledger
     * projection). Used for bootstrap/reconciliation and drain flat checks.
     */
    public Map<String, Object> accountSnapshot(String accountId)
            throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/strategy-center/accounts/"
            + encode(accountId));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("account snapshot HTTP " + response.statusCode()
                + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    public Map<String, Object> submit(OrderIntent intent) throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("strategyId", intent.strategyId());
        body.put("orsId", config.orsId());
        body.put("instrumentId", intent.instrumentId());
        body.put("side", intent.side() == Side.BUY ? "B" : "S");
        body.put("price", intent.price());
        body.put("qty", intent.qty());
        body.put("offset", intent.offset());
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

    public DeploymentState deploymentState() {
        try {
            HttpResponse<String> response = get("/api/v1/strategy-deployments/state?strategyId="
                + encode(config.strategyId()) + "&orsId=" + encode(config.orsId()));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return new DeploymentState("UNKNOWN", 0, 0);
            }
            Map<String, Object> row = mapper.readValue(response.body(), ROWS2);
            return new DeploymentState(
                String.valueOf(row.getOrDefault("status", "UNKNOWN")),
                number(row.get("deploymentId")),
                number(row.get("generation")));
        } catch (Exception ex) {
            return new DeploymentState("UNKNOWN", 0, 0);
        }
    }

    public void alert(OrderIntent intent, String reason) throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("strategyId", intent.strategyId());
        body.put("orsId", config.orsId());
        body.put("instrumentId", intent.instrumentId());
        body.put("side", intent.side() == Side.BUY ? "B" : "S");
        body.put("price", intent.price());
        body.put("qty", intent.qty());
        body.put("reason", reason);
        body.put("code", AlertCodes.of(reason));
        HttpResponse<String> response = post("/api/v1/strategy/alerts",
            mapper.writeValueAsString(body));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("strategy alert HTTP " + response.statusCode()
                + ": " + response.body());
        }
    }

    public List<Map<String, Object>> instruments() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/instruments");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("instruments HTTP " + response.statusCode() + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS);
    }

    public List<Map<String, Object>> instrumentSessions() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/instrument-sessions");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("instrument sessions HTTP " + response.statusCode()
                + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS);
    }

    /** The trading calendar of one month, used to date an option's expiry. */
    public Map<String, Object> calendarMonth(int year, int month) throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/calendar/month?year=" + year + "&month=" + month);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("calendar month HTTP " + response.statusCode()
                + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    /** Intraday phases of an instrument, as the calendar's session clock reports them. */
    public List<Map<String, Object>> sessionClock(String instrumentId)
            throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/calendar/session-clock?instrumentId="
            + encode(instrumentId));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("session clock HTTP " + response.statusCode()
                + ": " + response.body());
        }
        Map<String, Object> body = mapper.readValue(response.body(), ROWS2);
        Object sessions = body.get("sessions");
        if (!(sessions instanceof List<?> rows)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Object row : rows) {
            if (row instanceof Map<?, ?> map) {
                Map<String, Object> view = new LinkedHashMap<>();
                map.forEach((key, value) -> view.put(String.valueOf(key), value));
                out.add(view);
            }
        }
        return out;
    }

    public void runnerMetrics(Map<String, Object> metrics) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("strategyId", config.strategyId());
        body.put("orsId", config.orsId());
        body.put("metrics", metrics);
        try {
            post("/api/v1/telemetry/runner", mapper.writeValueAsString(body));
        } catch (Exception ex) {
            log.error("[metrics] telemetry post failed", QuantLinkLog.event("fin.runner.system.control_plane_client"), ex);
        }
    }

    public void riskReport(Map<String, Object> report) {
        try {
            post("/api/v1/strategy-runtime/risk-report",
                mapper.writeValueAsString(report));
        } catch (Exception ex) {
            log.error("[risk] report post failed", QuantLinkLog.event("fin.runner.system.control_plane_client"), ex);
        }
    }

    public Map<String, Object> indicatorGate(String strategyId)
            throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/indicators/gate?strategyId="
            + encode(strategyId));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("indicator gate HTTP " + response.statusCode()
                + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    public Map<String, Object> riskSnapshot() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/strategy-runtime/risk?strategyId="
            + encode(config.strategyId()));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("risk snapshot HTTP " + response.statusCode()
                + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    public Map<String, Object> commonRuntimeConfig() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/strategy-runtime/common?strategyId="
            + encode(config.strategyId()));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return Map.of();
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    public Map<String, Object> pairRuntimeConfig() throws IOException, InterruptedException {
        String url = "/api/v1/strategy-runtime/pair?strategyId="
            + encode(config.strategyId()) + "&orsId=" + encode(config.orsId())
            + "&version=" + encode(config.version());
        String deploymentId = config.get("deploymentId", "");
        if (!deploymentId.isBlank()) {
            url += "&deploymentId=" + encode(deploymentId);
        }
        HttpResponse<String> response = get(url);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return Map.of();
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    /** Drafts and bands the carry runner needs; read on the state thread only. */
    public Map<String, Object> carryRuntimeConfig() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/strategy-runtime/carry?strategyId="
            + encode(config.strategyId()));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("carry runtime config HTTP " + response.statusCode()
                + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    /** Publishes the carry desk snapshot; monitoring must never affect trading. */
    public void publishCarryState(String json) {
        try {
            post("/api/v1/strategy/carry-state", json);
        } catch (Exception ex) {
            log.error("[carry] state publish failed: {}", ex.toString(), QuantLinkLog.event("fin.runner.system.control_plane_client"));
        }
    }

    /** Waits for the desk's next stress request of this strategy (33 §8); null when none came. Stress thread only. */
    public String nextStressRequest() throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(config.controlPlaneUrl()
                + "/api/v1/strategy-runtime/stress/next?strategyId=" + encode(config.strategyId())))
            // the control plane answers 204 after 20 s without a request
            .timeout(Duration.ofSeconds(30))
            .GET();
        authorize(builder);
        HttpResponse<String> response = http.send(builder.build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() == 204) return null;
        if (response.statusCode() != 200) throw new IOException("stress request HTTP " + response.statusCode());
        return response.body();
    }

    /** The strategy's stress result; the control plane hands it to the waiting page. */
    public void sendStressResult(String json) throws IOException, InterruptedException {
        HttpResponse<String> response = post("/api/v1/strategy-runtime/stress/result", json);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("stress result HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    /** The per-contract controls in force for this strategy (docs/architecture/33 §3); state thread only. */
    public String legControls() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/strategies/" + encode(config.strategyId()) + "/leg-controls");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("leg controls HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    /** The strategy's receipt of its controls and its per-contract status; a failed post is retried next time. */
    public boolean ackLegControls(String json) {
        try {
            HttpResponse<String> response = post("/api/v1/strategy-runtime/leg-controls/ack", json);
            if (response.statusCode() >= 200 && response.statusCode() < 300) return true;
            log.error("[volrev] leg-control receipt HTTP {}: {}", response.statusCode(), response.body(), QuantLinkLog.event("fin.runner.system.control_plane_client"));
        } catch (Exception ex) {
            log.error("[volrev] leg-control receipt failed: {}", ex.toString(), QuantLinkLog.event("fin.runner.system.control_plane_client"));
        }
        return false;
    }

    /** Publishes one option-panel chain snapshot; a failed post loses one update, not the panel. */
    public boolean publishOptionPanel(String json) {
        try {
            HttpResponse<String> response = post("/api/v1/option-panel/state", json);
            return response.statusCode() >= 200 && response.statusCode() < 300;
        } catch (Exception ex) {
            log.error("[panel] state publish failed: {}", ex.toString(), QuantLinkLog.event("fin.runner.system.control_plane_client"));
            return false;
        }
    }

    public List<Map<String, Object>> openOrders(String strategyId) throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/strategy/orders/open?strategyId="
            + encode(strategyId));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("open orders HTTP " + response.statusCode() + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS);
    }

    public Map<String, Object> cancelOrder(long clientOrderId) throws IOException, InterruptedException {
        HttpResponse<String> response = post(
            "/api/v1/strategy/orders/" + clientOrderId + "/cancel", "{}");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("cancel order HTTP " + response.statusCode() + ": " + response.body());
        }
        return mapper.readValue(response.body(), ROWS2);
    }

    public void updatePairState(Map<String, Object> state) {
        Map<String, Object> body = new LinkedHashMap<>(state);
        body.put("strategyId", config.strategyId());
        body.put("orsId", config.orsId());
        body.put("updatedAt", Instant.now().toString());
        try {
            post("/api/v1/strategy/pair-state", mapper.writeValueAsString(body));
        } catch (Exception ignored) {
            // best effort
        }
    }

    public void updatePairState(FuturesPairStrategy.Snapshot snapshot, String mode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("strategyId", config.strategyId());
        body.put("orsId", config.orsId());
        body.put("mode", mode);
        body.put("leg1", snapshot.leg1());
        body.put("leg2", snapshot.leg2());
        body.put("priceRatio", snapshot.priceRatio());
        body.put("spread", snapshot.spread());
        body.put("avgSpread", snapshot.avg());
        body.put("leg1Bid", snapshot.leg1Bid());
        body.put("leg1Ask", snapshot.leg1Ask());
        body.put("leg2Bid", snapshot.leg2Bid());
        body.put("leg2Ask", snapshot.leg2Ask());
        body.put("leg1Net", snapshot.leg1Net());
        body.put("leg2Net", snapshot.leg2Net());
        body.put("pairPosition", snapshot.pairPosition());
        body.put("entryPending", snapshot.entryPending());
        body.put("entrySide", snapshot.entrySide());
        body.put("entrySpread", snapshot.entrySpread());
        body.put("exitSpread", snapshot.exitSpread());
        body.put("avgSpreadAway", snapshot.avgSpreadAway());
        body.put("tickSize", snapshot.tickSize());
        body.put("updatedAt", Instant.now().toString());
        try {
            post("/api/v1/strategy/pair-state", mapper.writeValueAsString(body));
        } catch (Exception ignored) {
            // state reporting is best effort; signal/alert path continues
        }
    }

    public ClientOrderIdBlock allocateClientOrderIds(long size)
        throws IOException, InterruptedException {
        HttpResponse<String> response = post("/api/v1/orders/client-id-block?size=" + size, "{}");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("client order id block HTTP " + response.statusCode()
                + ": " + response.body());
        }
        Map<String, Object> row = mapper.readValue(response.body(), ROWS2);
        return new ClientOrderIdBlock(number(row.get("base")), number(row.get("size")));
    }

    public Map<String, Object> executionContext() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/execution/contexts");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("execution contexts HTTP " + response.statusCode()
                + ": " + response.body());
        }
        List<Map<String, Object>> rows = mapper.readValue(response.body(), ROWS);
        for (Map<String, Object> row : rows) {
            if (config.orsId().equals(String.valueOf(row.get("ors_id")))) {
                if (accountId == null) {
                    accountId = String.valueOf(row.get("account_id"));
                }
                return row;
            }
        }
        throw new IOException("no RUNNING execution context for " + config.orsId());
    }

    public String accountId() {
        if (accountId != null) {
            return accountId;
        }
        try {
            Map<String, Object> row = executionContext();
            return row == null ? null : String.valueOf(row.get("account_id"));
        } catch (Exception ex) {
            return null;
        }
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public void reportHotState(String instanceId, String strategyId,
                               String loadedVersion, String pendingVersion,
                               String loadedConfigHash, String status) {
        String json = "{\"strategyId\":\"" + strategyId
            + "\",\"loadedVersion\":\"" + loadedVersion
            + "\",\"pendingVersion\":\"" + pendingVersion
            + "\",\"loadedConfigHash\":\"" + loadedConfigHash
            + "\",\"status\":\"" + status + "\"}";
        try {
            post("/api/v1/runtime/instances/" + encode(instanceId) + "/hot-state", json);
        } catch (Exception ignored) {
            // Monitoring must never affect trading.
        }
    }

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
