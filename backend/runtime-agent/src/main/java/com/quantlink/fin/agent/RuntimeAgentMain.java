package com.quantlink.fin.agent;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public final class RuntimeAgentMain {
    private static final DeployEnvironment DEPLOY_ENVIRONMENT = validateStartupEnvironment();
    private static final Logger log = LoggerFactory.getLogger(RuntimeAgentMain.class);

    private static DeployEnvironment validateStartupEnvironment() {
        DeployEnvironment environment = DeployEnvironment.current();
        environment.validateLogDir(System.getenv("LOG_DIR"));
        return environment;
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("runtime-agent");
        DeployEnvironment deployEnvironment = DEPLOY_ENVIRONMENT;
        Path configPath = Path.of("runtime-agent.properties");
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) {
                configPath = Path.of(args[++i]);
            }
        }
        AgentConfig.Config config = AgentConfig.load(configPath);
        String configuredLogDir = System.getProperty("qf.agent.logDir");
        if (configuredLogDir == null || configuredLogDir.isBlank()) {
            throw new IllegalArgumentException("qf.agent.logDir is required");
        }
        deployEnvironment.validateLogDir(configuredLogDir);
        Path logDir = Path.of(configuredLogDir);
        ProcessManager processes = new ProcessManager(config.instances(), logDir);
        OrsProcessManager ors = new OrsProcessManager(config.ors(), logDir);
        if (config.ors().autostart() && config.ors().configured()) {
            OrsProcessManager.Snapshot started = ors.start();
            log.info("[agent] autostart ORS {} status={} pid={}", started.orsId(), started.status(), started.pid(), QuantLinkLog.event("fin.agent.system.runtime_agent_main"));
        }
        AgentServer server = new AgentServer(config, processes, ors);
        server.start();
        HeartbeatClient heartbeat = new HeartbeatClient(config, processes, ors);
        heartbeat.start();
        log.info("[agent] listening on http://{}:{}", config.host(), server.port(), QuantLinkLog.event("fin.agent.system.runtime_agent_main"));
        log.info("[agent] instances={} controlPlane={}", config.instances().keySet(), (config.controlPlaneUrl().isBlank() ? "<disabled>" : config.controlPlaneUrl()), QuantLinkLog.event("fin.agent.system.runtime_agent_main"));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            heartbeat.close();
            server.close();
            processes.close();
            ors.close();
        }, "qf-agent-shutdown"));
    }
}
