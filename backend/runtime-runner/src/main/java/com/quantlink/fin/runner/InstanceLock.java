package com.quantlink.fin.runner;

import com.quantlink.fin.config.DeployEnvironment;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * P1-01: one runner per deployment instance.
 *
 * <p>The lock file lives in the shared run directory so an agent restart cannot
 * spawn a second runner next to an orphan that is still trading. The lock is an
 * OS file lock: it disappears with the process, so no stale-pid cleanup is
 * needed after a crash.</p>
 */
public final class InstanceLock implements AutoCloseable {
    private final FileChannel channel;
    private final FileLock lock;
    private final Path path;

    private InstanceLock(FileChannel channel, FileLock lock, Path path) {
        this.channel = channel;
        this.lock = lock;
        this.path = path;
    }

    public static Path lockPath(String runDir, String instanceId) {
        String dir = runDir == null || runDir.isBlank()
            ? DeployEnvironment.current().dataRoot().resolve("run").toString() : runDir;
        String safe = instanceId == null || instanceId.isBlank()
            ? "runner" : instanceId.replaceAll("[^A-Za-z0-9_.-]", "_");
        return Path.of(dir, safe + ".lock");
    }

    public static InstanceLock acquire(Path path) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        FileChannel channel = FileChannel.open(path,
            StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock lock;
        try {
            lock = channel.tryLock();
        } catch (OverlappingFileLockException ex) {
            channel.close();
            throw new IllegalStateException("runner instance already running: " + path, ex);
        }
        if (lock == null) {
            channel.close();
            throw new IllegalStateException("runner instance already running: " + path);
        }
        return new InstanceLock(channel, lock, path);
    }

    public Path path() {
        return path;
    }

    public Path pidFile() {
        String name = path.getFileName().toString();
        String base = name.endsWith(".lock")
            ? name.substring(0, name.length() - ".lock".length()) : name;
        return path.resolveSibling(base + ".pid");
    }

    /** Writes the current pid next to the lock so the agent can adopt the process. */
    public void writePidFile() throws IOException {
        Files.writeString(pidFile(), Long.toString(ProcessHandle.current().pid()));
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(pidFile());
        } catch (IOException ignored) {
            // A leftover pid file is harmless: the lock is authoritative.
        }
        try {
            if (lock.isValid()) lock.release();
        } catch (IOException ignored) {
            // Closing the channel releases the lock anyway.
        } finally {
            try {
                channel.close();
            } catch (IOException ignored) {
                // Nothing actionable on shutdown.
            }
        }
    }
}
