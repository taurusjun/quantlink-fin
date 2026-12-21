package com.quantlink.fin.runtime.process;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StopRequestTest {
    @TempDir
    Path dir;

    @Test
    void aRequestLeftByAnEarlierStopDoesNotEndTheNewRun() throws Exception {
        Path file = dir.resolve("panel.stop");
        Files.writeString(file, "");
        StopRequest stop = new StopRequest(file);
        assertFalse(Files.exists(file));
        assertFalse(stop.requested());
    }

    @Test
    void theRequestIsSeenOnceAndConsumed() throws Exception {
        Path file = dir.resolve("panel.stop");
        StopRequest stop = new StopRequest(file);
        assertFalse(stop.requested());
        Files.writeString(file, "");
        assertTrue(stop.requested());
        assertFalse(Files.exists(file));
        assertFalse(stop.requested());
    }
}
