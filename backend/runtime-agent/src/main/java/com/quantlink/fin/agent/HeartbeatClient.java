package com.quantlink.fin.agent;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Outbound-only Agent <-> control-plane channel. The control plane never calls
 * the agent; the agent registers, heartbeats, reports ORS/process status and
 * converges strategy processes from deployments.
 */
public final class HeartbeatClient implements AutoCloseable {
    private record Deployment(long id, String strategyId, String version,
                              String status, long generation) {
    }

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
    private final Map<Long, String> lastReported = new LinkedHashMap<>();
    private final Map<String, Long> appliedGeneration = new LinkedHashMap<>();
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
        beatAgent();
        superviseOrs();
        superviseStrategies();
        for (ProcessManager.Snapshot snapshot : processes.snapshots()) {
            String json = "{\"strategyId\":\"" + escape(snapshot.strategyId())
                + "\",\"version\":\"" + escape(snapshot.version())
                + "\",\"versionHash\":\"" + escape(snapshot.versionHash())
                + "\",\"status\":\"" + escape(snapshot.status())
                + "\",\"pid\":" + snapshot.pid() + "}";
            send("/api/v1/runtime/instances/" + snapshot.id() + "/heartbeat", json);
        }
    }

    /**
     * ORS is not activated by an admin endpoint. It is a child of the agent and
     * is supervised here; OrsProcessManager applies restart backoff.
     */
    private void superviseOrs() {
        if (!config.ors().configured() || !config.ors().autostart()) {
            return;
        }
        if (!ors.isRunning()) {
            ors.start();
        }
    }

    private void superviseStrategies() {
        String body = get("/api/v1/strategy-deployments/agent?agentId=" + agentId);
        Map<String, Deployment> deployments = parseDeployments(body);
        boolean orsReady = !config.ors().configured() || ors.isRunning();
        boolean localKill = processes.localKillEngaged();
        java.util.Set<String> configured = new java.util.HashSet<>();

        for (AgentConfig.Instance instance : config.instances().values()) {
            configured.add(instance.strategyId());
            Deployment deployment = deployments.get(instance.strategyId());
            boolean shouldRun = !localKill && orsReady && deployment != null
                && ("ACTIVE".equals(deployment.status())
                    || "INACTIVE".equals(deployment.status()));
            if (deployment != null && shouldRun && !deployment.version().equals(instance.version())) {
                if (processes.isRunning(instance.id())) {
                    processes.stop(instance.id());
                }
                report(deployment, "FAILED", "version mismatch local=" + instance.version()
                    + " deployment=" + deployment.version());
                continue;
            }
            if (shouldRun) {
                boolean generationChanged = deployment != null
                    && appliedGeneration.getOrDefault(instance.id(), -1L) != deployment.generation();
                if (processes.isRunning(instance.id()) && generationChanged) {
                    ProcessManager.Snapshot reloaded = processes.reload(instance.id());
                    appliedGeneration.put(instance.id(), deployment.generation());
                    report(deployment, "UP".equals(reloaded.status()) ? "RUNNING" : "FAILED",
                        "UP".equals(reloaded.status()) ? "" : reloaded.error());
                } else if (!processes.isRunning(instance.id())) {
                    ProcessManager.Snapshot started = processes.start(instance.id());
                    if (deployment != null) appliedGeneration.put(instance.id(), deployment.generation());
                    report(deployment, "UP".equals(started.status()) ? "RUNNING" : "FAILED",
                        "UP".equals(started.status()) ? "" : started.error());
                } else if (deployment != null) {
                    report(deployment, "RUNNING", "");
                }
            } else {
                if (processes.isRunning(instance.id())) {
                    processes.stop(instance.id());
                }
                if (deployment != null && localKill) {
                    report(deployment, "STOPPED", "local kill switch: " + processes.localKillFile());
                } else if (deployment != null && "INACTIVE".equals(deployment.status())) {
                    report(deployment, "STOPPED", "");
                }
            }
        }
        for (Deployment deployment : deployments.values()) {
            if (configured.contains(deployment.strategyId())) {
                continue;
            }
            String instanceId = "deploy-" + deployment.strategyId();
            boolean shouldRun = !localKill && orsReady
                && ("ACTIVE".equals(deployment.status())
                    || "INACTIVE".equals(deployment.status()));
            if (!shouldRun) {
                if (processes.isRunning(instanceId)) processes.stop(instanceId);
                if ("INACTIVE".equals(deployment.status())) report(deployment, "STOPPED", "");
                continue;
            }
            try {
                String runtime = get("/api/v1/strategy-deployments/by-strategy/"
                    + deployment.strategyId() + "/runtime-config");
                if (runtime == null || runtime.isBlank()) {
                    report(deployment, "FAILED",
                        "runtime config unavailable for " + deployment.strategyId());
                    continue;
                }
                String path = writeRuntimeConfig(instanceId, runtime);
                AgentConfig.Instance instance = new AgentConfig.Instance(
                    instanceId, deployment.strategyId(), deployment.version(),
                    System.getProperty("qf.runner.command",
                        "/opt/quantlink-fin/runtime-runner/bin/runtime-runner")
                        + " --config " + path,
                    System.getProperty("qf.runner.workDir", "/opt/quantlink-fin"),
                    false);
                boolean generationChanged = appliedGeneration.getOrDefault(instanceId, -1L)
                    != deployment.generation();
                if (processes.isRunning(instanceId) && generationChanged) {
                    processes.stop(instanceId);
                }
                if (!processes.isRunning(instanceId)) {
                    ProcessManager.Snapshot started = processes.start(instanceId, instance);
                    appliedGeneration.put(instanceId, deployment.generation());
                    report(deployment, "UP".equals(started.status()) ? "RUNNING" : "FAILED",
                        "UP".equals(started.status()) ? "" : started.error());
                } else {
                    report(deployment, "RUNNING", "");
                }
                configured.add(deployment.strategyId());
            } catch (Exception ex) {
                report(deployment, "FAILED", ex.getMessage() == null
                    ? ex.toString() : ex.getMessage());
            }
        }
    }

    private String writeRuntimeConfig(String instanceId, String runtime) throws Exception {
        String dir = System.getProperty("qf.runner.configDir",
            "/var/lib/quantlink-fin/deployments");
        java.nio.file.Path directory = java.nio.file.Path.of(dir);
        java.nio.file.Files.createDirectories(directory);
        String text = runtime
            + "\ncontrolPlaneUrl=" + config.controlPlaneUrl()
            + "\ncontrolPlaneUser=" + config.controlPlaneUser()
            + "\ncontrolPlanePassword=" + config.controlPlanePassword()
            + "\naeronDir=" + System.getProperty("qf.runner.aeronDir",
                "/var/lib/quantlink-fin/aeron")
            + "\n";
        java.nio.file.Path path = directory.resolve(instanceId + ".properties");
        java.nio.file.Files.writeString(path, text, StandardCharsets.UTF_8);
        return path.toString();
    }

    private Map<String, Deployment> parseDeployments(String body) {
        Map<String, Deployment> result = new LinkedHashMap<>();
        if (body == null || body.isBlank()) {
            return result;
        }
        Matcher objects = Pattern.compile("\\{([^}]*)\\}").matcher(body);
        while (objects.find()) {
            String item = objects.group(1);
            Matcher id = Pattern.compile("\"deployment_id\"\\s*:\\s*(\\d+)").matcher(item);
            Matcher strategy = Pattern.compile("\"strategy_id\"\\s*:\\s*\"([^\"]+)\"").matcher(item);
            Matcher version = Pattern.compile("\"strategy_version\"\\s*:\\s*\"([^\"]+)\"").matcher(item);
            Matcher status = Pattern.compile("\"status\"\\s*:\\s*\"([^\"]+)\"").matcher(item);
            Matcher generation = Pattern.compile("\"generation\"\\s*:\\s*(\\d+)").matcher(item);
            if (!id.find() || !strategy.find() || !version.find()
                || !status.find() || !generation.find()) {
                continue;
            }
            result.put(strategy.group(1), new Deployment(
                Long.parseLong(id.group(1)), strategy.group(1), version.group(1),
                status.group(1), Long.parseLong(generation.group(1))));
        }
        return result;
    }

    private void report(Deployment deployment, String actualState, String error) {
        String key = actualState + ":" + deployment.generation();
        if (key.equals(lastReported.get(deployment.id()))) {
            return;
        }
        String json = "{\"generation\":" + deployment.generation()
            + ",\"actualState\":\"" + actualState + "\",\"error\":\"" + escape(error) + "\"}";
        if (send("/api/v1/strategy-deployments/" + deployment.id() + "/ack", json)) {
            lastReported.put(deployment.id(), key);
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

    private void beatAgent() {
        String json = "{\"bootId\":\"" + bootId + "\",\"load\":{},\"slots\":[],\"ors\":"
            + orsJson() + "}";
        send("/api/v1/agents/" + agentId + "/heartbeat", json);
    }

    private String orsJson() {
        if (!ors.configured()) {
            return "null";
        }
        OrsProcessManager.Snapshot snapshot = ors.snapshot();
        return "{\"orsId\":\"" + escape(snapshot.orsId())
            + "\",\"status\":\"" + escape(snapshot.status())
            + "\",\"pid\":" + snapshot.pid()
            + ",\"startedAt\":\"" + escape(snapshot.startedAt())
            + "\",\"error\":\"" + escape(snapshot.error()) + "\"}";
    }

    private String get(String path) {
        String url = trimSlash(config.controlPlaneUrl()) + path;
        HttpRequest.Builder request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(3))
            .GET();
        authorize(request);
        if (config.token() != null && !config.token().isBlank()) {
            request.header("X-Agent-Token", config.token());
        }
        try {
            HttpResponse<String> response = http.send(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return response.statusCode() >= 200 && response.statusCode() < 300 ? response.body() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean send(String path, String json) {
        String url = trimSlash(config.controlPlaneUrl()) + path;
        HttpRequest.Builder request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(3))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        authorize(request);
        if (config.token() != null && !config.token().isBlank()) {
            request.header("X-Agent-Token", config.token());
        }
        try {
            HttpResponse<Void> response = http.send(request.build(),
                HttpResponse.BodyHandlers.discarding());
            return response.statusCode() >= 200 && response.statusCode() < 300;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void authorize(HttpRequest.Builder request) {
        if (config.controlPlanePassword().isEmpty()) {
            return;
        }
        String auth = config.controlPlaneUser() + ":" + config.controlPlanePassword();
        request.header("Authorization", "Basic "
            + Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
    }

    private static String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            return "unknown";
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
