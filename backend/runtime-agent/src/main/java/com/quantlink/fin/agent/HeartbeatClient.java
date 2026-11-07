package com.quantlink.fin.agent;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class HeartbeatClient implements AutoCloseable {
    private final AgentConfig.Config config;
    private final ProcessManager processes;
    private final OrsProcessManager ors;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "qf-heartbeat");
        thread.setDaemon(true);
        return thread;
    });
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2))
        .build();
    private final String agentId = System.getProperty("qf.agent.id", "agent-" + hostname());
    private final String bootId = UUID.randomUUID().toString();
    private volatile boolean registered;

    public HeartbeatClient(AgentConfig.Config config, ProcessManager processes,
                           OrsProcessManager ors) {
        this.config = config;
        this.processes = processes;
        this.ors = ors;
    }

    public void start() {
        if (config.controlPlaneUrl() == null || config.controlPlaneUrl().isBlank()) {
            return;
        }
        scheduler.scheduleAtFixedRate(this::beat,
            config.heartbeatSeconds(), config.heartbeatSeconds(), TimeUnit.SECONDS);
    }

    private void beat() {
        if (!registered && !register()) {
            return;
        }
        String heartbeat = beatAgent();
        applyOrsActions(heartbeat);
        superviseStrategies();
        ackDeployments();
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

    private void superviseStrategies() {
        boolean orsReady = !config.ors().configured() || ors.isRunning();
        for (AgentConfig.Instance instance : config.instances().values()) {
            if (!instance.autostart()) {
                continue;
            }
            if (orsReady) {
                if (!processes.isRunning(instance.id())) {
                    processes.start(instance.id());
                }
            } else {
                processes.stop(instance.id());
            }
        }
    }

    private void ackDeployments() {
        String body = get("/api/v1/strategy-deployments/pending?agentId=" + agentId);
        if (body == null || body.isBlank()) return;
        Matcher objects = Pattern.compile("\\{([^}]*)\\}").matcher(body);
        while (objects.find()) {
            String item = objects.group(1);
            Matcher id = Pattern.compile("\"deployment_id\"\\s*:\\s*(\\d+)").matcher(item);
            Matcher strategy = Pattern.compile("\"strategy_id\"\\s*:\\s*\"([^\"]+)\"").matcher(item);
            Matcher version = Pattern.compile("\"strategy_version\"\\s*:\\s*\"([^\"]+)\"").matcher(item);
            Matcher generation = Pattern.compile("\"generation\"\\s*:\\s*(\\d+)").matcher(item);
            if (!id.find() || !strategy.find() || !version.find() || !generation.find()) continue;
            boolean running = processes.snapshots().stream().anyMatch(s ->
                s.strategyId().equals(strategy.group(1)) && s.version().equals(version.group(1))
                    && "UP".equals(s.status()));
            String actual = running ? "RUNNING" : "FAILED";
            String error = running ? "" : "strategy process not running";
            String json = "{\"generation\":" + generation.group(1)
                + ",\"actualState\":\"" + actual + "\",\"error\":\"" + escape(error) + "\"}";
            send("/api/v1/strategy-deployments/" + id.group(1) + "/ack", json);
        }
    }

    private String get(String path) {
        String url = trimSlash(config.controlPlaneUrl()) + path;
        HttpRequest.Builder request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(3))
            .GET();
        if (!config.controlPlanePassword().isEmpty()) {
            String auth = config.controlPlaneUser() + ":" + config.controlPlanePassword();
            request.header("Authorization", "Basic "
                + Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return response.statusCode() >= 200 && response.statusCode() < 300 ? response.body() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean register() {
        String json = "{\"agentId\":\"" + escape(agentId)
            + "\",\"hostname\":\"" + escape(hostname())
            + "\",\"version\":\"0.1.0\",\"bootId\":\"" + bootId
            + "\",\"capabilities\":{\"instances\":" + processes.snapshots().size() + "}}";
        if (!send("/api/v1/agents/register", json)) {
            return false;
        }
        registered = true;
        return true;
    }

    private String beatAgent() {
        String json = "{\"bootId\":\"" + bootId + "\",\"load\":{},\"slots\":[]}";
        return sendForBody("/api/v1/agents/" + agentId + "/heartbeat", json);
    }

    private void applyOrsActions(String body) {
        if (body == null || body.isBlank()) {
            return;
        }
        Matcher objects = Pattern.compile("\\{([^}]*)\\}").matcher(body);
        while (objects.find()) {
            String item = objects.group(1);
            Matcher type = Pattern.compile("\"type\"\\s*:\\s*\"(START_ORS|DRAIN_ORS|STOP_ORS)\"")
                .matcher(item);
            Matcher id = Pattern.compile("\"orsId\"\\s*:\\s*\"([^\"]+)\"").matcher(item);
            if (!type.find() || !id.find()) {
                continue;
            }
            String action = type.group(1);
            String orsId = id.group(1);
            if (!ors.configured()) {
                continue;
            }
            if (!config.ors().orsId().isBlank() && !config.ors().orsId().equals(orsId)) {
                continue;
            }
            if ("START_ORS".equals(action)) {
                if (!ors.isRunning()) {
                    ors.start();
                }
            } else {
                ors.stop();
            }
        }
    }

    private boolean send(String path, String json) {
        return sendForBody(path, json) != null;
    }

    private String sendForBody(String path, String json) {
        String url = trimSlash(config.controlPlaneUrl()) + path;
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
            HttpResponse<String> response = http.send(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return response.statusCode() >= 200 && response.statusCode() < 300 ? response.body() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            return "unknown";
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\"", "\\\"");
    }

    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
