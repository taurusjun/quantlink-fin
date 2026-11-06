package com.quantlink.fin.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class HeartbeatClient implements AutoCloseable {
    private final AgentConfig.Config config;
    private final ProcessManager processes;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "qf-heartbeat");
        thread.setDaemon(true);
        return thread;
    });
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2))
        .build();

    public HeartbeatClient(AgentConfig.Config config, ProcessManager processes) {
        this.config = config;
        this.processes = processes;
    }

    public void start() {
        if (config.controlPlaneUrl() == null || config.controlPlaneUrl().isBlank()) {
            return;
        }
        scheduler.scheduleAtFixedRate(this::beat,
            config.heartbeatSeconds(), config.heartbeatSeconds(), TimeUnit.SECONDS);
    }

    private void beat() {
        for (ProcessManager.Snapshot snapshot : processes.snapshots()) {
            String json = "{\"strategyId\":\"" + snapshot.strategyId()
                + "\",\"version\":\"" + snapshot.version()
                + "\",\"status\":\"" + snapshot.status()
                + "\",\"pid\":" + snapshot.pid() + "}";
            String url = trimSlash(config.controlPlaneUrl())
                + "/api/v1/runtime/instances/" + snapshot.id() + "/heartbeat";
            HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            if (!config.controlPlanePassword().isEmpty()) {
                String auth = config.controlPlaneUser() + ":" + config.controlPlanePassword();
                request.header("Authorization", "Basic "
                    + Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
            }
            try {
                http.send(request.build(), HttpResponse.BodyHandlers.discarding());
            } catch (Exception ignored) {
                // control plane may be down; next heartbeat retries
            }
        }
    }

    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
