package com.quantlink.fin.runner;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.fin.config.ConfigException;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import com.quantlink.fin.aeron.AeronStreams;

import java.util.Properties;

public final class RunnerConfig {
    private final Properties properties;

    private RunnerConfig(Properties properties) {
        this.properties = properties;
    }

    public static RunnerConfig fromMap(java.util.Map<String, String> values) {
        Properties properties = new Properties();
        values.forEach((key, value) -> {
            if (value != null && !value.isBlank()) properties.setProperty(key, value);
        });
        RunnerConfig config = new RunnerConfig(properties);
        config.validate();
        return config;
    }

    public static RunnerConfig load(Path path) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path)) {
            properties.load(reader);
        }
        RunnerConfig config = new RunnerConfig(properties);
        config.validate();
        return config;
    }

    private void validate() {
        required("strategyId");
        required("strategyType");
        required("orsId");
        required("controlPlaneUrl");
        if (pollMillis() < 1) {
            throw new ConfigException("pollMillis", "must be >= 1");
        }
        if (mdStream() < 0) {
            throw new ConfigException("mdStream", "must be >= 0");
        }
        if (loopSleepNanos() < 0) {
            throw new ConfigException("loopSleepNanos", "must be >= 0");
        }
        if ("aeron".equalsIgnoreCase(get("orderMode", ""))
            && mdStream() <= 0 && !getBoolean("allowHttpMarketData", false)) {
            throw new ConfigException("mdStream",
                "Aeron order mode requires direct Aeron market data (mdStream > 0)");
        }
    }

    public String strategyId() {
        return required("strategyId");
    }

    public String strategyType() {
        return required("strategyType");
    }

    public String version() {
        return get("version", "v0.1.0");
    }

    public String orsId() {
        return required("orsId");
    }

    public String controlPlaneUrl() {
        String value = required("controlPlaneUrl");
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    public String controlPlaneUser() {
        return get("controlPlaneUser", "");
    }

    public String controlPlanePassword() {
        return get("controlPlanePassword", "");
    }

    public long pollMillis() {
        return getLong("pollMillis", 500);
    }

    /** Hot-path loop sleep. Aeron direct mode should not inherit the HTTP poll cadence. */
    public long loopSleepMillis() {
        return Math.max(1, getLong("loopSleepMillis", mdStream() > 0 ? 1 : pollMillis()));
    }

    /** Sub-millisecond park for direct Aeron mode; 0 means use loopSleepMillis. */
    public long loopSleepNanos() {
        return Math.max(0, getLong("loopSleepNanos", mdStream() > 0 ? 200_000L : 0));
    }

    public long positionRefreshMillis() {
        return getLong("positionRefreshMillis", 5000);
    }

    public double initialCash() {
        return getDouble("initialCash", 1_000_000);
    }

    public long orderThrottleMillis() {
        return getLong("orderThrottleMillis", 3000);
    }

    public long maxTickAgeMillis() {
        return getLong("maxTickAgeMillis", 5000);
    }

    public long drainTimeoutMillis() {
        return Math.max(1000, getLong("drainTimeoutMillis", 120_000));
    }

    public String aeronDir() {
        return get("aeronDir", "");
    }

    /** Local, control-plane-independent kill switch. The agent refuses to start while it exists. */
    public String localKillFile() {
        return get("localKillFile",
            DeployEnvironment.current().dataRoot().resolve("KILL").toString());
    }

    public int mdStream() {
        return getInt("mdStream", 0);
    }

    public String mdChannel() {
        return get("mdChannel", AeronStreams.CHANNEL);
    }

    public String orderChannel() {
        return get("orderChannel", AeronStreams.CHANNEL);
    }

    public String cancelChannel() {
        return get("cancelChannel", AeronStreams.CHANNEL);
    }

    public String updateChannel() {
        return get("updateChannel", AeronStreams.CHANNEL);
    }

    public String tradeChannel() {
        return get("tradeChannel", AeronStreams.CHANNEL);
    }

    public String get(String key, String fallback) {
        String value = properties.getProperty(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    public int getInt(String key, int fallback) {
        String value = properties.getProperty(key);
        return value == null || value.isBlank() ? fallback : Integer.parseInt(value.trim());
    }

    public double getDouble(String key, double fallback) {
        String value = properties.getProperty(key);
        return value == null || value.isBlank() ? fallback : Double.parseDouble(value.trim());
    }

    public boolean getBoolean(String key, boolean fallback) {
        String value = properties.getProperty(key);
        return value == null || value.isBlank() ? fallback : Boolean.parseBoolean(value.trim());
    }

    public Properties properties() {
        return properties;
    }

    /** Deterministic fingerprint used to detect a hot-reload version/config change. */
    public String fingerprint() {
        java.util.TreeMap<String, String> sorted = new java.util.TreeMap<>();
        for (String key : properties.stringPropertyNames()) {
            sorted.put(key, properties.getProperty(key));
        }
        return sorted.toString();
    }

    public long getLong(String key, long fallback) {
        String value = properties.getProperty(key);
        return value == null || value.isBlank() ? fallback : Long.parseLong(value.trim());
    }

    private String required(String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new ConfigException(key, "required in runner config");
        }
        return value.trim();
    }
}
