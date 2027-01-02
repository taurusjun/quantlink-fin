package com.quantlink.fin.runner;

import com.quantlink.fin.config.DeployEnvironment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runner.db.DeploymentMapper;
import com.quantlink.fin.runner.db.RunnerDatabase;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads a runner configuration directly from the deployment tables. The agent
 * only supplies the deployment id and database connection environment; strategy
 * business settings stay in PostgreSQL.
 *
 * <p>Database access goes through MyBatis ({@link RunnerDatabase}); this class
 * runs once at startup and must never be called from the strategy loop.</p>
 */
public final class DeploymentConfigLoader {
    private static final ObjectMapper JSON = new ObjectMapper();

    private DeploymentConfigLoader() {
    }

    public static RunnerConfig load(long deploymentId) throws Exception {
        Map<String, Object> row = RunnerDatabase.withMapper(DeploymentMapper.class,
            mapper -> mapper.load(deploymentId));
        if (row == null) {
            throw new IllegalStateException("deployment not found: " + deploymentId);
        }
        Map<String, String> out = new LinkedHashMap<>();
        put(out, "strategyId", value(row, "strategy_id"));
        put(out, "instanceId", System.getProperty("qf.instance.id",
            "deploy-" + value(row, "strategy_id")));
        put(out, "deploymentId", System.getProperty("qf.deployment.id",
            String.valueOf(deploymentId)));
        put(out, "strategyType", value(row, "strategy_type"));
        put(out, "version", value(row, "strategy_version"));
        put(out, "orsId", value(row, "target_ors_id"));
        put(out, "accountId", value(row, "account_id"));
        put(out, "agentId", value(row, "target_agent_id"));
        put(out, "counterpartyId", value(row, "venue_id"));
        put(out, "orderMode", "aeron");
        put(out, "orderChannel", value(row, "order_channel"));
        put(out, "cancelChannel", value(row, "cancel_channel"));
        put(out, "updateChannel", value(row, "update_channel"));
        put(out, "tradeChannel", value(row, "trade_channel"));
        put(out, "mdChannel", value(row, "md_channel"));
        put(out, "orderStream", value(row, "order_stream"));
        put(out, "cancelStream", value(row, "cancel_stream"));
        put(out, "updateStream", value(row, "update_stream"));
        put(out, "tradeStream", value(row, "trade_stream"));
        put(out, "mdStream", value(row, "md_stream"));
        put(out, "fencingToken", value(row, "fencing_token"));
        put(out, "pollMillis", "500");
        put(out, "positionRefreshMillis", "5000");
        put(out, "orderThrottleMillis", "3000");
        put(out, "maxPriceDeviationPct", "1.0");
        put(out, "controlPlaneUrl", env("QF_CONTROL_PLANE_URL", null,
            "http://127.0.0.1:18081"));
        put(out, "controlPlaneUser", env("QF_CONTROL_PLANE_USER", null, "test_admin"));
        put(out, "controlPlanePassword", env("QF_CONTROL_PLANE_PASSWORD", null, "test"));
        put(out, "aeronDir", env("QF_AERON_DIR", null,
            DeployEnvironment.current().dataRoot().resolve("aeron").toString()));
        // the runner's local files; unset keeps them under the deployment data root
        String runnerDir = env("QF_RUNNER_DIR", null, "");
        if (!runnerDir.isBlank()) {
            String safe = String.valueOf(value(row, "strategy_id")).replaceAll("[^A-Za-z0-9_.-]", "_");
            put(out, "cacheDir", Path.of(runnerDir, "runner-cache", safe).toString());
            put(out, "tradeDedupFile", Path.of(runnerDir, "runner-" + safe + ".trades").toString());
            put(out, "localKillFile", Path.of(runnerDir, "KILL").toString());
        }
        // strategies with a nested config (vol_reversion) parse the whole document themselves
        put(out, "strategyConfigJson", value(row, "config_json"));
        Map<String, Object> config = parse(value(row, "config_json"));
        put(out, "trading247", String.valueOf(Boolean.TRUE.equals(config.get("trading247"))));
        for (String key : List.of("underlying", "expiry", "leg1", "leg2",
            "optionId", "underlyingId", "strike", "years", "rate", "iv", "call",
            "tickSize", "quoteWidthTicks", "maxPosition", "positionSkewTicks",
            "hedgeInstrumentId", "deltaThreshold", "maxOrderQty")) {
            Object value = config.get(key);
            if (value != null && !(value instanceof Map) && !(value instanceof List)) {
                put(out, key, String.valueOf(value));
            }
        }
        Object quoting = config.get("quoting");
        if (quoting instanceof Map<?, ?> quotingMap) {
            put(out, "maxPosition", quotingMap.get("maxPosition"));
            put(out, "maxLoss", quotingMap.get("maxLoss"));
        }
        return RunnerConfig.fromMap(out);
    }

    private static String value(Map<String, Object> row, String key) {
        Object value = row.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Map<String, Object> parse(String json) {
        try {
            Object value = JSON.readValue(json == null ? "{}" : json, Map.class);
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                map.forEach((key, item) -> out.put(String.valueOf(key), item));
                return out;
            }
        } catch (Exception ignored) {
            // Empty config is valid for pair runners.
        }
        return Map.of();
    }

    private static void put(Map<String, String> out, String key, Object value) {
        if (value != null && !String.valueOf(value).isBlank()) {
            out.put(key, String.valueOf(value).trim());
        }
    }

    private static String env(String key, String legacy, String fallback) {
        String value = System.getenv(key);
        if ((value == null || value.isBlank()) && legacy != null) value = System.getenv(legacy);
        if ((value == null || value.isBlank())) value = System.getProperty(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
