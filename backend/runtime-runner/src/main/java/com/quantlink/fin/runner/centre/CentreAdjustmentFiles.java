package com.quantlink.fin.runner.centre;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The centre service's local copy of each chain's adjustment,
 * {@code <centre dir>/center-<chain>.adjust.json} next to the centre state
 * (docs/architecture/33 §5.2). Read first at start, so an unreachable control plane
 * never turns into "no adjustment".
 */
public final class CentreAdjustmentFiles {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path dir;

    public CentreAdjustmentFiles(Path dir) {
        this.dir = dir;
    }

    Path file(String chainId) {
        return dir.resolve("center-" + chainId + ".adjust.json");
    }

    /** Written whole and moved into place: a crash leaves the previous version, never half a file. */
    public void save(CentreAdjustment adjustment) throws IOException {
        Files.createDirectories(dir);
        Path target = file(adjustment.chainId());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(adjustment.toJson()),
            StandardCharsets.UTF_8);
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** The saved version, or null when there is none; an unreadable file is an error, not "none". */
    public CentreAdjustment load(String chainId) throws IOException {
        Path path = file(chainId);
        if (!Files.exists(path)) return null;
        return CentreAdjustment.parse(JSON.readTree(Files.readString(path, StandardCharsets.UTF_8)));
    }
}
