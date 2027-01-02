package com.quantlink.fin.runtime.process;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A stop request left as a file, for hosts that cannot signal the process.
 *
 * <p>On Linux the scheduler stops the panel with SIGTERM. A Windows console
 * process has no such signal a script can send: Ctrl+C reaches it only from
 * its own console, and ending the process skips the shutdown hook that saves
 * the quote centre. The session script there writes this file instead, and the
 * panel exits normally, running the same hook.</p>
 *
 * <p>A request older than the process is removed on start: a file left behind
 * by an earlier stop must not end the run that was just started.</p>
 */
public final class StopRequest {
    private static final Logger log = LoggerFactory.getLogger(StopRequest.class);

    private final Path file;

    public StopRequest(Path file) {
        this.file = file;
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot clear stop file " + file, ex);
        }
    }

    public Path file() {
        return file;
    }

    /** True once the file appears; the file is consumed so the request counts once. */
    public boolean requested() {
        if (!Files.exists(file)) return false;
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            log.error("[stop] cannot remove stop file {}: {}", file, ex.getMessage(), QuantLinkLog.event("fin.runtime.system.stop_request"));
        }
        return true;
    }

    /**
     * Watches {@code file} on a daemon thread and exits the process normally (shutdown hooks run)
     * once it appears. {@code who} names the process in the two log lines.
     */
    public static void watch(Path file, String who) {
        StopRequest stop = new StopRequest(file);
        log.info("[{}] stops when {} appears", who, file, QuantLinkLog.event("fin.runtime.system.stop_request"));
        Thread watcher = new Thread(() -> {
            try {
                while (!stop.requested()) {
                    Thread.sleep(500);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
            log.info("[{}] stop requested by {}; exiting normally", who, file, QuantLinkLog.event("fin.runtime.system.stop_request"));
            System.exit(0);
        }, "qf-stop-file");
        watcher.setDaemon(true);
        watcher.start();
    }
}
