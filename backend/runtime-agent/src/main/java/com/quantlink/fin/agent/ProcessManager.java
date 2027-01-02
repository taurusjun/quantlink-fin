package com.quantlink.fin.agent;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Supervises runtime processes. The control plane never kills a process
 * directly; it asks the local agent, and the agent applies the desired state.
 */
public final class ProcessManager implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ProcessManager.class);

    public record Snapshot(
        String id,
        String strategyId,
        String version,
        String status,
        long pid,
        String startedAt,
        String error,
        String versionHash
    ) {
    }

    private static final class Managed {
        AgentConfig.Instance config;
        Process process;
        /** P1-01: a runner that survived an agent restart, tracked by pid. */
        Long adoptedPid;
        Instant startedAt;
        long lastStartAt;
        /** Consecutive exits within 10s; stops the restart storm on bad config. */
        int rapidFailures;
        String status = "STOPPED";
        String error = "";
    }

    private final Map<String, Managed> instances = new LinkedHashMap<>();
    private final Path logDir;
    private final long stopTimeoutSeconds = Long.parseLong(
        System.getenv().getOrDefault("QF_PROCESS_STOP_TIMEOUT_SECONDS", "180"));
    private final Path localKillFile = Path.of(
        System.getenv().getOrDefault("QF_LOCAL_KILL_FILE",
            DeployEnvironment.current().dataRoot().resolve("KILL").toString()));

    public ProcessManager(Map<String, AgentConfig.Instance> configs, Path logDir) {
        this.logDir = logDir;
        configs.forEach((id, config) -> {
            Managed managed = new Managed();
            managed.config = config;
            instances.put(id, managed);
        });
    }

    public synchronized Snapshot start(String id, AgentConfig.Instance config) {
        Managed managed = instances.get(id);
        if (managed == null) {
            managed = new Managed();
            instances.put(id, managed);
        }
        boolean configChanged = managed.config == null || !managed.config.equals(config);
        managed.config = config;
        if (configChanged) {
            managed.rapidFailures = 0;
        }
        return start(id);
    }

    public synchronized Snapshot start(String id) {
        Managed managed = required(id);
        if (managed.process != null && managed.process.isAlive()) {
            return snapshot(managed);
        }
        if (managed.rapidFailures >= 3) {
            managed.status = "FAILED";
            managed.error = "runner exited " + managed.rapidFailures
                + " times within 10s (bad config or crash); see log "
                + logDir.resolve(id + ".log");
            return snapshot(managed);
        }
        Long orphan = livePid(id);
        if (orphan != null) {
            // P1-01: adopt instead of spawning a second runner.
            managed.adoptedPid = orphan;
            managed.status = "UP";
            managed.startedAt = Instant.now();
            managed.error = "";
            log.warn("[proc] adopted existing runner id={} pid={}", id, orphan, QuantLinkLog.event("fin.agent.system.process_manager"));
            return snapshot(managed);
        }
        if (localKillEngaged()) {
            managed.status = "STOPPED";
            managed.error = "local kill switch engaged: " + localKillFile;
            return snapshot(managed);
        }
        try {
            Files.createDirectories(logDir);
            Path workDir = Path.of(managed.config.workDir());
            Files.createDirectories(workDir);
            Path log = logDir.resolve(id + ".log");
            List<String> command = List.of(managed.config.command().trim().split("\\s+"));
            ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
            managed.process = builder.start();
            managed.startedAt = Instant.now();
            managed.lastStartAt = System.currentTimeMillis();
            managed.status = "UP";
            managed.error = "";
        } catch (Exception ex) {
            managed.status = "ERROR";
            managed.error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        return snapshot(managed);
    }

    public synchronized Snapshot stop(String id) {
        Managed managed = required(id);
        if (managed.adoptedPid != null) {
            ProcessHandle.of(managed.adoptedPid).ifPresent(handle -> {
                handle.destroy();
                try {
                    handle.onExit().get(8, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    handle.destroyForcibly();
                }
            });
            managed.adoptedPid = null;
            managed.status = "STOPPED";
            return snapshot(managed);
        }
        Process process = managed.process;
        if (process != null && process.isAlive()) {
            process.destroy();
            try {
                // SIGTERM starts the runner's local drain (cancel -> flatten ->
                // flat confirmation). Do not force-kill while it is still flat.
                if (!process.waitFor(stopTimeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)) {
                    log.error("[agent] process {} did not drain within {}s; force killing", id, stopTimeoutSeconds, QuantLinkLog.event("fin.agent.system.process_manager"));
                    process.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
        managed.process = null;
        managed.status = "STOPPED";
        return snapshot(managed);
    }

    public synchronized Snapshot reload(String id) {
        stop(id);
        Managed managed = instances.get(id);
        if (managed != null) managed.rapidFailures = 0;
        return start(id);
    }

    public boolean localKillEngaged() {
        return Files.exists(localKillFile);
    }

    public Path localKillFile() {
        return localKillFile;
    }

    public synchronized boolean isRunning(String id) {
        Managed managed = instances.get(id);
        if (managed == null) return false;
        if (managed.process != null && !managed.process.isAlive()) {
            // Count the death here too: superviseStrategies asks isRunning()
            // before snapshots() would have noticed the exit.
            long lifetime = System.currentTimeMillis() - managed.lastStartAt;
            managed.rapidFailures = lifetime < 10_000 ? managed.rapidFailures + 1 : 0;
            managed.process = null;
            managed.status = "DOWN";
        }
        if (managed.process != null && managed.process.isAlive()) return true;
        if (managed.adoptedPid != null) {
            boolean alive = ProcessHandle.of(managed.adoptedPid)
                .map(ProcessHandle::isAlive).orElse(false);
            if (!alive) {
                managed.adoptedPid = null;
                managed.status = "DOWN";
            }
            return alive;
        }
        return false;
    }

    public synchronized List<Snapshot> snapshots() {
        List<Snapshot> out = new ArrayList<>();
        instances.values().forEach(managed -> {
            if (managed.process != null && !managed.process.isAlive()) {
                long lifetime = System.currentTimeMillis() - managed.lastStartAt;
                managed.rapidFailures = lifetime < 10_000 ? managed.rapidFailures + 1 : 0;
                managed.process = null;
                managed.status = "DOWN";
            }
            if (managed.adoptedPid != null && !ProcessHandle.of(managed.adoptedPid)
                .map(ProcessHandle::isAlive).orElse(false)) {
                managed.adoptedPid = null;
                managed.status = "DOWN";
            }
            out.add(snapshot(managed));
        });
        return out;
    }

    private Snapshot snapshot(Managed managed) {
        long pid = managed.process != null ? managed.process.pid()
            : managed.adoptedPid == null ? 0 : managed.adoptedPid;
        return new Snapshot(
            managed.config.id(),
            managed.config.strategyId(),
            managed.config.version(),
            managed.status,
            pid,
            managed.startedAt == null ? "" : managed.startedAt.toString(),
            managed.error,
            artifactHash(managed.config)
        );
    }

    /** Pid file written by the runner instance lock (see InstanceLock). */
    private static Long livePid(String id) {
        try {
            String dir = System.getenv().getOrDefault("QF_RUN_DIR",
                DeployEnvironment.current().dataRoot().resolve("run").toString());
            String safe = id.replaceAll("[^A-Za-z0-9_.-]", "_");
            Path file = Path.of(dir, safe + ".pid");
            if (!Files.isRegularFile(file)) return null;
            long pid = Long.parseLong(Files.readString(file).trim());
            return ProcessHandle.of(pid).filter(ProcessHandle::isAlive)
                .map(ProcessHandle::pid).orElse(null);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String artifactHash(AgentConfig.Instance config) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(config.command().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            digest.update(config.version().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String[] parts = config.command().trim().split("\\s+");
            for (int i = 0; i + 1 < parts.length; i++) {
                if ("--config".equals(parts[i])) {
                    Path path = Path.of(parts[i + 1]);
                    if (Files.isRegularFile(path)) {
                        digest.update(Files.readAllBytes(path));
                    }
                    break;
                }
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (Exception ex) {
            return "";
        }
    }

    private Managed required(String id) {
        Managed managed = instances.get(id);
        if (managed == null) {
            throw new IllegalArgumentException("unknown instance: " + id);
        }
        return managed;
    }

    @Override
    public synchronized void close() {
        instances.keySet().forEach(this::stop);
    }
}
