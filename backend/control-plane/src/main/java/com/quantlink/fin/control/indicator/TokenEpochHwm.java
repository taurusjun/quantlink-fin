package com.quantlink.fin.control.indicator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Durable high-water mark for tokenEpoch. It must never move backwards: a
 * database value below the file means the database was restored from PITR and
 * the caller must bump the epoch before publishing again.
 */
public final class TokenEpochHwm {
    private final Path file;

    public TokenEpochHwm(Path file) {
        this.file = file;
    }

    public long read() throws IOException {
        if (!Files.exists(file)) return 0L;
        String text = Files.readString(file, StandardCharsets.UTF_8).trim();
        try {
            long value = Long.parseLong(text);
            if (value < 0) throw new NumberFormatException("negative");
            return value;
        } catch (NumberFormatException ex) {
            throw new IOException("corrupt tokenEpoch HWM: " + file, ex);
        }
    }

    public long ensureAtLeast(long databaseValue) throws IOException {
        long current = read();
        if (current >= databaseValue) return current;
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, Long.toString(databaseValue), StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
        return databaseValue;
    }
}
