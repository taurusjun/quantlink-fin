package com.quantlink.fin.agent;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

public final class AgentServer implements AutoCloseable {
    private final AgentConfig.Config config;
    private final ProcessManager processes;
    private final OrsProcessManager ors;
    private final HttpServer server;

    public AgentServer(AgentConfig.Config config, ProcessManager processes,
                       OrsProcessManager ors) throws IOException {
        this.config = config;
        this.processes = processes;
        this.ors = ors;
        this.server = HttpServer.create(new InetSocketAddress(config.host(), config.port()), 0);
        this.server.createContext("/health", this::health);
        this.server.createContext("/instances", this::instances);
        this.server.createContext("/ors", this::ors);
    }

    public AgentServer(AgentConfig.Config config, ProcessManager processes) throws IOException {
        this(config, processes, new OrsProcessManager(config.ors(), Path.of("agent-logs")));
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    private void health(HttpExchange exchange) throws IOException {
        send(exchange, 200, "{\"status\":\"UP\",\"instances\":" + processes.snapshots().size()
            + ",\"ors\":" + orsJson(ors.snapshot(), ors.health()) + "}");
    }

    private void ors(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (!authorized(exchange)) {
            send(exchange, 401, "{\"error\":\"unauthorized\"}");
            return;
        }
        if ("/ors/status".equals(path)) {
            send(exchange, 200, orsJson(ors.snapshot(), ors.health()));
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            send(exchange, 405, "{\"error\":\"ORS is managed by the agent lifecycle\"}");
            return;
        }
        send(exchange, 404, "{\"error\":\"not found\"}");
    }

    private static String orsJson(OrsProcessManager.Snapshot snapshot,
                                  java.util.Map<String, String> health) {
        return "{\"orsId\":\"" + escape(snapshot.orsId())
            + "\",\"status\":\"" + escape(snapshot.status())
            + "\",\"pid\":" + snapshot.pid()
            + ",\"startedAt\":\"" + escape(snapshot.startedAt())
            + "\",\"error\":\"" + escape(snapshot.error())
            + "\",\"loginStatus\":\"" + escape(health.getOrDefault("loggedIn", "false"))
            + "\",\"loginAt\":\"" + escape(health.getOrDefault("updatedAt", "")) + "\"}";
    }

    private void instances(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if ("/instances".equals(path)) {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                send(exchange, 405, "{\"error\":\"method not allowed\"}");
                return;
            }
            send(exchange, 200, snapshotsJson(processes.snapshots()));
            return;
        }
        if (!authorized(exchange)) {
            send(exchange, 401, "{\"error\":\"unauthorized\"}");
            return;
        }
        String[] parts = path.split("/");
        if (parts.length != 4 || !"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            send(exchange, 404, "{\"error\":\"not found\"}");
            return;
        }
        String id = parts[2];
        String action = parts[3];
        try {
            ProcessManager.Snapshot snapshot = switch (action) {
                case "start" -> processes.start(id);
                case "stop" -> processes.stop(id);
                case "reload" -> processes.reload(id);
                default -> null;
            };
            if (snapshot == null) {
                send(exchange, 404, "{\"error\":\"unknown action\"}");
            } else {
                send(exchange, 200, snapshotJson(snapshot));
            }
        } catch (IllegalArgumentException ex) {
            send(exchange, 404, "{\"error\":\"" + escape(ex.getMessage()) + "\"}");
        }
    }

    private boolean authorized(HttpExchange exchange) {
        if (config.token() == null || config.token().isBlank()) {
            return true;
        }
        return config.token().equals(exchange.getRequestHeaders().getFirst("X-Agent-Token"));
    }

    private static String snapshotsJson(List<ProcessManager.Snapshot> snapshots) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < snapshots.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(snapshotJson(snapshots.get(i)));
        }
        return out.append(']').toString();
    }

    private static String snapshotJson(ProcessManager.Snapshot snapshot) {
        return "{\"id\":\"" + escape(snapshot.id())
            + "\",\"strategyId\":\"" + escape(snapshot.strategyId())
            + "\",\"version\":\"" + escape(snapshot.version())
            + "\",\"versionHash\":\"" + escape(snapshot.versionHash())
            + "\",\"status\":\"" + escape(snapshot.status())
            + "\",\"pid\":" + snapshot.pid()
            + ",\"startedAt\":\"" + escape(snapshot.startedAt())
            + "\",\"error\":\"" + escape(snapshot.error()) + "\"}";
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
