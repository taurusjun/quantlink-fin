package com.quantlink.fin.indicator.slice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import io.aeron.Aeron;

/** Standalone P3 indicator engine runtime. */
public final class IndicatorRuntimeMain {
    private static final DeployEnvironment DEPLOY_ENVIRONMENT = validateStartupEnvironment();
    private static final Logger log = LoggerFactory.getLogger(IndicatorRuntimeMain.class);

    private IndicatorRuntimeMain() {
    }

    private static DeployEnvironment validateStartupEnvironment() {
        DeployEnvironment environment = DeployEnvironment.current();
        environment.validateLogDir(System.getenv("LOG_DIR"));
        return environment;
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("indicator-engine");
        try {
            run(args);
        } catch (Throwable ex) {
            log.error("[indicator-engine] fatal at startup: {}; exiting for systemd restart", ex, QuantLinkLog.event("fin.indicator.system.indicator_runtime_main"));
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        DEPLOY_ENVIRONMENT.validateLogDir(System.getenv("LOG_DIR"));
        String controlPlane = "http://127.0.0.1:18081";
        String user = "test_admin";
        String password = "test";
        String engineId = "indicator-engine-simnow";
        String counterparty = "SIMNOW";
        String agentId = "agent-simnow-01";
        String aeronDir = "";
        String mdChannel = "aeron:ipc";
        int mdStream = 1100;
        long ttlSeconds = 60;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--control-plane" -> controlPlane = args[++i];
                case "--user" -> user = args[++i];
                case "--password" -> password = args[++i];
                case "--engine-id" -> engineId = args[++i];
                case "--counterparty" -> counterparty = args[++i];
                case "--agent-id" -> agentId = args[++i];
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--md-channel" -> mdChannel = args[++i];
                case "--md-stream" -> mdStream = Integer.parseInt(args[++i]);
                case "--lease-ttl" -> ttlSeconds = Long.parseLong(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        Aeron aeron = Aeron.connect(context);
        ControlPlaneIndicatorClient client =
            new ControlPlaneIndicatorClient(controlPlane, user, password);
        NoopArchive archive = new NoopArchive(mdStream);
        RemoteLeaseAuthority leases =
            new RemoteLeaseAuthority(client, counterparty, agentId, ttlSeconds);
        ValueStore values = new ValueStore(leases);
        IndicatorRuntime runtime = new IndicatorRuntime(archive, values, client,
            counterparty, engineId, agentId, ttlSeconds);
        AeronMarketDataFeed feed = new AeronMarketDataFeed(aeron, mdChannel, mdStream,
            counterparty, "SHFE");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                feed.close();
            } catch (Throwable ignored) {
                // Best effort during shutdown.
            }
            try {
                runtime.close();
            } catch (Throwable ignored) {
                // Control-plane may already be down; systemd still stops us.
            }
            try {
                aeron.close();
            } catch (Throwable ignored) {
                // Best effort.
            }
        }));
        runtime.start(feed);
        log.info("[indicator-engine] started engine={} counterparty={} md={}", engineId, counterparty, mdStream, QuantLinkLog.event("fin.indicator.system.indicator_runtime_main"));
        long lastLog = 0;
        long lastPublish = 0;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(1_000);
                if (System.currentTimeMillis() - lastPublish >= 5_000) {
                    lastPublish = System.currentTimeMillis();
                    runtime.publishValues();
                }
                if (System.currentTimeMillis() - lastLog > 30_000) {
                    lastLog = System.currentTimeMillis();
                    runtime.renew();
                    log.info("[indicator-engine] values={}", runtime.values(), QuantLinkLog.event("fin.indicator.system.indicator_runtime_main"));
                }
            }
        } catch (RuntimeException ex) {
            log.error("[indicator-engine] fatal: {}; exiting for systemd restart", ex.getMessage(), QuantLinkLog.event("fin.indicator.system.indicator_runtime_main"));
            System.exit(1);
        }
    }
}
