package com.quantlink.fin.telemetry;

import com.quantlink.fin.config.DeployEnvironment;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * ClickHouse HTTP interface writer. No JDBC driver dependency; the insert uses
 * JSONEachRow, which ClickHouse parses natively.
 */
public final class ClickHouseTelemetrySink implements TelemetrySink {
    public record Config(
        String host,
        int port,
        String database,
        String user,
        String password,
        Duration timeout
    ) {
        public Config {
            if (host == null || host.isBlank()) {
                throw new IllegalArgumentException("host is required");
            }
            if (database == null || database.isBlank()) {
                throw new IllegalArgumentException("database is required");
            }
            if (user == null || user.isBlank()) {
                throw new IllegalArgumentException("user is required");
            }
            DeployEnvironment environment = DeployEnvironment.current();
            environment.validateClickHouseDb(database);
            environment.validateClickHouseUser(user);
            if (timeout == null) {
                timeout = Duration.ofSeconds(3);
            }
        }

        public static Config fromEnv() {
            return new Config(
                System.getenv().getOrDefault("QF_CLICKHOUSE_HOST", "127.0.0.1"),
                Integer.parseInt(System.getenv().getOrDefault("QF_CLICKHOUSE_PORT", "8123")),
                requiredEnv("QF_CLICKHOUSE_DB"),
                requiredEnv("QF_CLICKHOUSE_USER"),
                System.getenv().getOrDefault("QF_CLICKHOUSE_PASSWORD", ""),
                Duration.ofMillis(Long.parseLong(System.getenv().getOrDefault("QF_CLICKHOUSE_TIMEOUT_MS", "3000")))
            );
        }

        private static String requiredEnv(String key) {
            String value = System.getenv(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(key + " is required");
            }
            return value;
        }
    }

    private final Config config;
    private final HttpClient http;

    public ClickHouseTelemetrySink(Config config) {
        this.config = config;
        this.http = HttpClient.newBuilder()
            .connectTimeout(config.timeout())
            .build();
    }

    @Override
    public void write(TelemetryEvent event) {
        writeAll(List.of(event));
    }

    @Override
    public void writeAll(List<? extends TelemetryEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        java.util.Map<String, List<TelemetryEvent>> byTable = new java.util.LinkedHashMap<>();
        for (TelemetryEvent event : events) {
            byTable.computeIfAbsent(event.table(), ignored -> new ArrayList<>()).add(event);
        }
        for (Map.Entry<String, List<TelemetryEvent>> entry : byTable.entrySet()) {
            StringBuilder body = new StringBuilder();
            for (TelemetryEvent event : entry.getValue()) {
                body.append(event.toJson()).append('\n');
            }
            insert(entry.getKey(), body.toString());
        }
    }

    private void insert(String table, String body) {
        String sql = "INSERT INTO " + table + " FORMAT JSONEachRow";
        String url = "http://" + config.host() + ":" + config.port()
            + "/?database=" + encode(config.database())
            + "&query=" + encode(sql);
        HttpRequest.Builder request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(config.timeout())
            .header("Content-Type", "application/x-ndjson")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (!config.password().isEmpty()) {
            String auth = config.user() + ":" + config.password();
            request.header("Authorization", "Basic "
                + Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
        }
        try {
            HttpResponse<String> response = http.send(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("ClickHouse insert failed: HTTP " + response.statusCode()
                    + " " + response.body());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ClickHouse insert interrupted", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("ClickHouse insert failed", ex);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
