package com.quantlink.fin.agent;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Supervises the single ORS/CTP adapter process owned by this agent. It is
 * deliberately separate from strategy instances: one agent = one ORS.
 */
public final class OrsProcessManager implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(OrsProcessManager.class);

    public record Snapshot(String orsId, String status, long pid, String startedAt, String error) {
    }

    private final AgentConfig.Ors config;
    private final Path logDir;
    private static final int MAX_RESTARTS = 3;
    private Process process;
    private Instant startedAt;
    private Instant nextStartAt = Instant.EPOCH;
    private int failures;
    private boolean downHandled;
    private String status = "STOPPED";
    private String error = "";

    public OrsProcessManager(AgentConfig.Ors config, Path logDir) {
        this.config = config;
        this.logDir = logDir;
    }

    public boolean configured() {
        return config.configured();
    }

    /** Account-session health written by the CTP adapter after login/query. */
    public synchronized Map<String, String> health() {
        Map<String, String> out = new LinkedHashMap<>();
        String path = config.healthFile();
        if (path == null || path.isBlank()) {
            path = DeployEnvironment.current().dataRoot()
                .resolve("health/ors-" + config.orsId() + ".health").toString();
        }
        try {
            if (Files.exists(Path.of(path))) {
                for (String line : Files.readAllLines(Path.of(path))) {
                    int split = line.indexOf('=');
                    if (split > 0) {
                        out.put(line.substring(0, split).trim(),
                            line.substring(split + 1).trim());
                    }
                }
            }
        } catch (Exception ignored) {
            // Missing health is reported as not logged in by the caller.
        }
        return out;
    }

    public synchronized Snapshot start() {
        if (!configured()) {
            status = "NOT_CONFIGURED";
            error = "ors.command and ors.healthFile are empty";
            return snapshot();
        }
        if (config.external()) {
            return externalSnapshot();
        }
        if (process != null && process.isAlive()) {
            return snapshot();
        }
        if (failures >= MAX_RESTARTS) {
            status = "HALTED";
            error = "ORS exited " + failures + " times; manual release/activate required";
            return snapshot();
        }
        if (Instant.now().isBefore(nextStartAt)) {
            return snapshot();
        }
        try {
            Files.createDirectories(logDir);
            Path workDir = Path.of(config.workDir());
            Files.createDirectories(workDir);
            Path logFile = logDir.resolve("ors-" + safe(config.orsId()) + ".log");
            List<String> command = List.of(config.command().trim().split("\\s+"));
            ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
            process = builder.start();
            startedAt = Instant.now();
            downHandled = false;
            status = "UP";
            error = "";
            log.info("[agent] started ORS {} pid={}", config.orsId(), process.pid(), QuantLinkLog.event("fin.agent.system.ors_process_manager"));
            signalArchiveRearm();
        } catch (Exception ex) {
            failures++;
            nextStartAt = Instant.now().plusSeconds(Math.min(300, 30L * failures));
            status = "ERROR";
            error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            log.error("[agent] failed to start ORS {}: {}", config.orsId(), error, QuantLinkLog.event("fin.agent.system.ors_process_manager"));
        }
        return snapshot();
    }

    public synchronized Snapshot stop() {
        if (config.external()) {
            status = "STOPPED";
            return snapshot();
        }
        Process current = process;
        if (current != null && current.isAlive()) {
            current.destroy();
            try {
                if (!current.waitFor(8, TimeUnit.SECONDS)) {
                    current.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                current.destroyForcibly();
            }
        }
        process = null;
        failureReset();
        status = "STOPPED";
        return snapshot();
    }

    public synchronized boolean isRunning() {
        if (config.external()) {
            return externalHealthy();
        }
        return process != null && process.isAlive();
    }

    public synchronized Snapshot snapshot() {
        if (config.external()) {
            return externalSnapshot();
        }
        if (process != null && !process.isAlive() && !"STOPPED".equals(status) && !downHandled) {
            downHandled = true;
            failures++;
            long backoff = Math.min(300, 30L * failures);
            nextStartAt = Instant.now().plusSeconds(backoff);
            status = "DOWN";
            error = "ORS exited; restart backoff " + backoff + "s";
            log.error("[agent] ORS {} exited; backoff {}s ({}/{})", config.orsId(), backoff, failures, MAX_RESTARTS, QuantLinkLog.event("fin.agent.system.ors_process_manager"));
        }
        return new Snapshot(config.orsId(), status,
            process == null ? 0 : process.pid(),
            startedAt == null ? "" : startedAt.toString(), error);
    }

    private boolean externalHealthy() {
        try {
            return java.nio.file.Files.isRegularFile(java.nio.file.Path.of(config.healthFile()))
                && System.currentTimeMillis() - java.nio.file.Files.getLastModifiedTime(
                    java.nio.file.Path.of(config.healthFile())).toMillis() < 10_000;
        } catch (Exception ex) {
            return false;
        }
    }

    private Snapshot externalSnapshot() {
        boolean healthy = externalHealthy();
        status = healthy ? "UP" : "DOWN";
        error = healthy ? "" : "sim-local health file missing or stale: " + config.healthFile();
        return new Snapshot(config.orsId(), status, 0, "", error);
    }

    private void failureReset() {
        failures = 0;
        downHandled = false;
        nextStartAt = Instant.EPOCH;
        error = "";
    }

    private static void signalArchiveRearm() {
        try {
            Path trigger = DeployEnvironment.current().dataRoot()
                .resolve("archive-rearm");
            Files.writeString(trigger, Instant.now().toString());
        } catch (Exception ex) {
            log.warn("[agent] archive rearm trigger failed: {}", ex.getMessage(), QuantLinkLog.event("fin.agent.system.ors_process_manager"));
        }
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "unknown"
            : value.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    @Override
    public synchronized void close() {
        stop();
    }
}
