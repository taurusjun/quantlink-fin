package com.quantlink.fin.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeAgentTest {
    @TempDir
    Path temp;

    @Test
    void configParsesInstances() throws Exception {
        Path config = temp.resolve("agent.properties");
        Files.writeString(config, """
            host=127.0.0.1
            port=19100
            token=secret
            controlPlaneUrl=http://127.0.0.1:8080
            controlPlaneUser=test_admin
            controlPlanePassword=test
            ors.id=ors-test-001
            ors.command=sleep 30
            ors.workDir=.
            ors.autostart=false
            instances=sim-1-au-opt
            instance.sim-1-au-opt.strategyId=TEST-STRAT-OPT-01
            instance.sim-1-au-opt.version=v0.1.0
            instance.sim-1-au-opt.command=sleep 30
            instance.sim-1-au-opt.workDir=.
            instance.sim-1-au-opt.autostart=true
            """);
        AgentConfig.Config loaded = AgentConfig.load(config);
        assertEquals(19100, loaded.port());
        assertEquals("secret", loaded.token());
        assertEquals("TEST-STRAT-OPT-01", loaded.instances().get("sim-1-au-opt").strategyId());
        assertEquals("sleep 30", loaded.instances().get("sim-1-au-opt").command());
        assertEquals("ors-test-001", loaded.ors().orsId());
        assertEquals("sleep 30", loaded.ors().command());
        assertTrue(loaded.ors().configured());
    }

    @Test
    void processManagerStartsAndStops() {
        AgentConfig.Instance instance = new AgentConfig.Instance(
            "test", "s1", "v0.1.0", "sleep 30", temp.toString(), false);
        try (ProcessManager manager = new ProcessManager(Map.of("test", instance), temp.resolve("logs"))) {
            ProcessManager.Snapshot started = manager.start("test");
            assertEquals("UP", started.status());
            assertTrue(started.pid() > 0);
            assertTrue(manager.isRunning("test"));

            ProcessManager.Snapshot stopped = manager.stop("test");
            assertEquals("STOPPED", stopped.status());
        }
    }
}
