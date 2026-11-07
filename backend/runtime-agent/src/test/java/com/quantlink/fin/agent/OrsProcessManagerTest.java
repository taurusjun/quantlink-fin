package com.quantlink.fin.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrsProcessManagerTest {
    @TempDir
    Path temp;

    @Test
    void startsAndStopsConfiguredOrsCommand() {
        AgentConfig.Ors config = new AgentConfig.Ors(
            "ors-test-001", "sleep 30", temp.toString(), false);
        try (OrsProcessManager manager = new OrsProcessManager(config, temp.resolve("logs"))) {
            assertTrue(manager.configured());
            OrsProcessManager.Snapshot started = manager.start();
            assertEquals("UP", started.status());
            assertTrue(started.pid() > 0);
            assertTrue(manager.isRunning());

            OrsProcessManager.Snapshot stopped = manager.stop();
            assertEquals("STOPPED", stopped.status());
            assertFalse(manager.isRunning());
        }
    }

    @Test
    void reportsNotConfiguredWithoutCommand() {
        try (OrsProcessManager manager = new OrsProcessManager(
            AgentConfig.Ors.none(), temp.resolve("logs"))) {
            assertFalse(manager.configured());
            assertEquals("NOT_CONFIGURED", manager.start().status());
        }
    }
}
