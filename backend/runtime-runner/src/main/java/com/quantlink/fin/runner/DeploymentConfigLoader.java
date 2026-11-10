package com.quantlink.fin.runner;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads a runner configuration directly from the deployment tables. The agent
 * only supplies the deployment id and database connection environment; strategy
 * business settings stay in PostgreSQL.
 */
public final class DeploymentConfigLoader {
    private static final ObjectMapper JSON = new ObjectMapper();

    private DeploymentConfigLoader() {
    }

    public static RunnerConfig load(long deploymentId) throws Exception {
        String url = env("QF_DB_URL", "QF_PG_URL",
            "jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow");
        String user = env("QF_DB_USER", "QF_PG_USER", "quantlink");
        String password = env("QF_DB_PASSWORD", "QF_PG_PASSWORD", "quantlink");
        String sql = """
            SELECT d.strategy_id, d.strategy_version, d.target_agent_id,
                   d.target_ors_id, d.account_id, s.strategy_type,
                   s.config_json::text AS config_json,
                   o.order_channel, o.order_stream, o.cancel_channel, o.cancel_stream,
                   o.update_channel, o.update_stream, o.trade_channel, o.trade_stream,
                   o.md_channel, o.md_stream, o.fencing_token
            FROM strategy_deployments d
            JOIN strategies s ON s.id = d.strategy_id
            LEFT JOIN ors_instances o ON o.ors_id = d.target_ors_id
            WHERE d.deployment_id = ?
            """;
        try (Connection connection = DriverManager.getConnection(url, user, password);
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, deploymentId);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("deployment not found: " + deploymentId);
                }
                Map<String, String> out = new LinkedHashMap<>();
                put(out, "strategyId", rs.getString("strategy_id"));
                put(out, "instanceId", System.getProperty("qf.instance.id",
                    "deploy-" + rs.getString("strategy_id")));
                put(out, "deploymentId", System.getProperty("qf.deployment.id",
                    String.valueOf(deploymentId)));
                put(out, "strategyType", rs.getString("strategy_type"));
                put(out, "version", rs.getString("strategy_version"));
                put(out, "orsId", rs.getString("target_ors_id"));
                put(out, "accountId", rs.getString("account_id"));
                put(out, "agentId", rs.getString("target_agent_id"));
                put(out, "orderMode", "aeron");
                put(out, "orderChannel", rs.getString("order_channel"));
                put(out, "cancelChannel", rs.getString("cancel_channel"));
                put(out, "updateChannel", rs.getString("update_channel"));
                put(out, "tradeChannel", rs.getString("trade_channel"));
                put(out, "mdChannel", rs.getString("md_channel"));
                put(out, "orderStream", rs.getString("order_stream"));
                put(out, "cancelStream", rs.getString("cancel_stream"));
                put(out, "updateStream", rs.getString("update_stream"));
                put(out, "tradeStream", rs.getString("trade_stream"));
                put(out, "mdStream", rs.getString("md_stream"));
                put(out, "fencingToken", rs.getString("fencing_token"));
                put(out, "pollMillis", "500");
                put(out, "positionRefreshMillis", "5000");
                put(out, "orderThrottleMillis", "3000");
                put(out, "maxPriceDeviationPct", "1.0");
                put(out, "controlPlaneUrl", env("QF_CONTROL_PLANE_URL", null,
                    "http://127.0.0.1:18081"));
                put(out, "controlPlaneUser", env("QF_CONTROL_PLANE_USER", null, "test_admin"));
                put(out, "controlPlanePassword", env("QF_CONTROL_PLANE_PASSWORD", null, "test"));
                put(out, "aeronDir", env("QF_AERON_DIR", null,
                    "/var/lib/quantlink-fin/aeron"));
                Map<String, Object> config = parse(rs.getString("config_json"));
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
        }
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
