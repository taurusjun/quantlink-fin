package com.quantlink.fin.runner.panel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quantlink.fin.runtime.panel.center.CenterTrack;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The centre's file and its backup copy in the live database: a save reaches
 * both, and a start takes the copy whose centre ran further.
 */
class CenterStoreTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** The control plane's table, kept in memory. */
    private static final class MemoryBackup implements CenterStore.Backup {
        final Map<String, String> rows = new ConcurrentHashMap<>();
        boolean down;

        @Override
        public String load(String chainId) throws IOException {
            if (down) throw new IOException("control plane unreachable");
            return rows.get(chainId);
        }

        @Override
        public boolean save(String chainId, String json) {
            if (down) return false;
            rows.put(chainId, json);
            return true;
        }
    }

    private static CenterTrack.State state(double spread) {
        return new CenterTrack.State("ag", null, List.of(spread), null);
    }

    private static String saved(CenterTrack.State state, long savedAtMs) {
        return CenterStore.JsonFiles.encode(state, savedAtMs).toString();
    }

    @Test
    void aSaveWritesTheFileAndSendsTheSameStateToTheDatabase(@TempDir Path directory) throws Exception {
        MemoryBackup backup = new MemoryBackup();
        CenterStore store = CenterStore.replicated(directory, backup);
        store.save("ag2702", state(0.0012));
        store.close();

        JsonNode file = JSON.readTree(directory.resolve("center-ag2702.json").toFile());
        JsonNode copy = JSON.readTree(backup.rows.get("ag2702"));
        assertEquals(file, copy, "the database keeps exactly what the file holds");
        assertEquals(CenterStore.JsonFiles.ALGORITHM, copy.path("algorithm").asText());
        assertTrue(copy.path("savedAt").asLong() > 0);
    }

    @Test
    void aNewHostStartsFromTheDatabaseCopyAndKeepsItAsItsFile(@TempDir Path directory) {
        MemoryBackup backup = new MemoryBackup();
        backup.rows.put("ag2702", saved(state(0.0021), 1_000));
        CenterTrack.State restored = CenterStore.replicated(directory, backup).load("ag2702");
        assertEquals(List.of(0.0021), restored.spreads());
        assertTrue(Files.isRegularFile(directory.resolve("center-ag2702.json")), "written down for the next start");
    }

    /** A track whose centre last updated at {@code seconds} into the session of {@code day}. */
    private static CenterTrack.State centred(double spread, String day, double seconds) {
        LocalDate at = LocalDate.parse(day);
        SurfaceCenter.State center = new SurfaceCenter.State(new double[SurfaceCenter.KGRID.length],
            at, at, seconds, List.of());
        return new CenterTrack.State("ag", null, List.of(spread), center);
    }

    @Test
    void theCopyWhoseCentreRanFurtherWins(@TempDir Path directory) throws Exception {
        MemoryBackup backup = new MemoryBackup();
        CenterStore.JsonFiles files = new CenterStore.JsonFiles(directory);
        files.write("ag2702", CenterStore.JsonFiles.encode(centred(0.0011, "2026-12-17", 9_000), 2_000));
        backup.rows.put("ag2702", saved(centred(0.0099, "2026-12-17", 6_000), 1_000));
        assertEquals(List.of(0.0011), CenterStore.replicated(directory, backup).load("ag2702").spreads(),
            "the file is further on: the database copy lags behind it");

        backup.rows.put("ag2702", saved(centred(0.0033, "2026-12-18", 60), 3_000));
        assertEquals(List.of(0.0033), CenterStore.replicated(directory, backup).load("ag2702").spreads(),
            "the database copy is a trading day further: another host ran the chain since");
    }

    @Test
    void aCopyStampedInTheFutureByAWrongClockDoesNotWin(@TempDir Path directory) {
        MemoryBackup backup = new MemoryBackup();
        new CenterStore.JsonFiles(directory).write("ag2702",
            CenterStore.JsonFiles.encode(centred(0.0011, "2026-12-18", 9_000), 1_000));
        // saved an hour ahead of the real clock, but its centre is older
        backup.rows.put("ag2702", saved(centred(0.0099, "2026-12-18", 3_000), 1_000 + 3_600_000));
        assertEquals(List.of(0.0011), CenterStore.replicated(directory, backup).load("ag2702").spreads());
    }

    @Test
    void anUndecodableDatabaseCopyLeavesTheFileAlone(@TempDir Path directory) throws Exception {
        MemoryBackup backup = new MemoryBackup();
        CenterStore.JsonFiles files = new CenterStore.JsonFiles(directory);
        files.write("ag2702", CenterStore.JsonFiles.encode(centred(0.0011, "2026-12-17", 9_000), 1_000));
        ObjectNode broken = CenterStore.JsonFiles.encode(centred(0.0099, "2026-12-18", 60), 2_000);
        ((ObjectNode) broken.path("center")).put("seedDay", "not a day");
        backup.rows.put("ag2702", JSON.writeValueAsString(broken));
        assertEquals(List.of(0.0011), CenterStore.replicated(directory, backup).load("ag2702").spreads());
        assertEquals(List.of(0.0011), CenterStore.files(directory).load("ag2702").spreads(),
            "the file still holds the good copy");
    }

    @Test
    void anUnreachableDatabaseLeavesTheFile(@TempDir Path directory) {
        MemoryBackup backup = new MemoryBackup();
        new CenterStore.JsonFiles(directory).write("ag2702", CenterStore.JsonFiles.encode(state(0.0011), 2_000));
        backup.down = true;
        CenterStore store = CenterStore.replicated(directory, backup);
        assertEquals(List.of(0.0011), store.load("ag2702").spreads());
        // and a save still writes the file
        store.save("ag2702", state(0.0044));
        store.close();
        assertEquals(List.of(0.0044), CenterStore.files(directory).load("ag2702").spreads());
    }

    @Test
    void aCopyOfAnotherAlgorithmIsNotRestored(@TempDir Path directory) throws Exception {
        MemoryBackup backup = new MemoryBackup();
        ObjectNode other = CenterStore.JsonFiles.encode(state(0.0012), 5_000);
        other.put("algorithm", "scheme-d-center-m16");
        backup.rows.put("ag2702", JSON.writeValueAsString(other));
        assertNull(CenterStore.replicated(directory, backup).load("ag2702"));
    }
}
