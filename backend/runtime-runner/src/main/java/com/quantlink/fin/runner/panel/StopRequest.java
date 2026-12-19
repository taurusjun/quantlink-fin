package com.quantlink.fin.runner.panel;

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
final class StopRequest {
    private final Path file;

    StopRequest(Path file) {
        this.file = file;
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot clear stop file " + file, ex);
        }
    }

    Path file() {
        return file;
    }

    /** True once the file appears; the file is consumed so the request counts once. */
    boolean requested() {
        if (!Files.exists(file)) return false;
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            System.err.println("[panel] cannot remove stop file " + file + ": " + ex.getMessage());
        }
        return true;
    }
}
