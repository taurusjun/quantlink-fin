package com.quantlink.fin.agent;

import java.nio.file.Path;

public final class RuntimeAgentMain {
    public static void main(String[] args) throws Exception {
        Path configPath = Path.of("runtime-agent.properties");
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) {
                configPath = Path.of(args[++i]);
            }
        }
        AgentConfig.Config config = AgentConfig.load(configPath);
        Path logDir = Path.of(System.getProperty("qf.agent.logDir", "agent-logs"));
        ProcessManager processes = new ProcessManager(config.instances(), logDir);
        config.instances().forEach((id, instance) -> {
            if (instance.autostart()) {
                ProcessManager.Snapshot snapshot = processes.start(id);
                System.out.println("[agent] autostart " + id + " status=" + snapshot.status()
                    + " pid=" + snapshot.pid());
            }
        });

        AgentServer server = new AgentServer(config, processes);
        server.start();
        HeartbeatClient heartbeat = new HeartbeatClient(config, processes);
        heartbeat.start();
        System.out.println("[agent] listening on http://" + config.host() + ":" + server.port());
        System.out.println("[agent] instances=" + config.instances().keySet()
            + " controlPlane=" + (config.controlPlaneUrl().isBlank() ? "<disabled>" : config.controlPlaneUrl()));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            heartbeat.close();
            server.close();
            processes.close();
        }, "qf-agent-shutdown"));
    }
}
