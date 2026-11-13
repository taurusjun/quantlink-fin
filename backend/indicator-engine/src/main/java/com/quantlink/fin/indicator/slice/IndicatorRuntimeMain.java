package com.quantlink.fin.indicator.slice;

import io.aeron.Aeron;

/** Standalone P3 indicator engine runtime. */
public final class IndicatorRuntimeMain {
    private IndicatorRuntimeMain() {
    }

    public static void main(String[] args) throws Exception {
        try {
            run(args);
        } catch (Throwable ex) {
            System.err.println("[indicator-engine] fatal at startup: " + ex
                + "; exiting for systemd restart");
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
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
        System.out.println("[indicator-engine] started engine=" + engineId
            + " counterparty=" + counterparty + " md=" + mdStream);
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
                    System.out.println("[indicator-engine] values=" + runtime.values());
                }
            }
        } catch (RuntimeException ex) {
            System.err.println("[indicator-engine] fatal: " + ex.getMessage()
                + "; exiting for systemd restart");
            System.exit(1);
        }
    }
}
