package com.quantlink.fin.runner;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runner.volrev.VolRevRunner;
import com.quantlink.fin.aeron.OrderUpdateEnvelope;
import com.quantlink.fin.aeron.TradeEnvelope;
import com.quantlink.fin.aeron.VenuePorts;
import com.quantlink.fin.runtime.engine.RuntimeEngine;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.runtime.strategy.OrderSink;
import com.quantlink.fin.runtime.strategy.FuturesPairStrategy;
import com.quantlink.fin.runtime.strategy.Strategy;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Long-running strategy process. It always evaluates market data and strategy
 * logic. Whether the resulting intent becomes an order or a trader alert is
 * controlled by the deployment state:
 *
 *   ACTIVE   -> submit order intent
 *   INACTIVE -> emit alert only (trader decides)
 *   other    -> drop
 */
public final class RuntimeRunnerMain {
    private static final DeployEnvironment DEPLOY_ENVIRONMENT = validateStartupEnvironment();
    private static final Logger log = LoggerFactory.getLogger(RuntimeRunnerMain.class);

    private static DeployEnvironment validateStartupEnvironment() {
        DeployEnvironment environment = DeployEnvironment.current();
        environment.validateLogDir(System.getenv("LOG_DIR"));
        return environment;
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("runtime-runner");
        DeployEnvironment deployEnvironment = DEPLOY_ENVIRONMENT;
        Path configPath = null;
        Long deploymentId = null;
        String instanceId = null;
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) {
                configPath = Path.of(args[++i]);
            } else if ("--strategy".equals(args[i]) && i + 1 < args.length) {
                configPath = Path.of(args[++i] + ".properties");
            } else if ("--deployment-id".equals(args[i]) && i + 1 < args.length) {
                deploymentId = Long.parseLong(args[++i]);
            } else if ("--instance-id".equals(args[i]) && i + 1 < args.length) {
                instanceId = args[++i];
            }
        }
        if (instanceId != null) System.setProperty("qf.instance.id", instanceId);
        if (deploymentId != null) System.setProperty("qf.deployment.id", String.valueOf(deploymentId));
        if (configPath == null && deploymentId == null) {
            log.error("usage: runtime-runner --deployment-id <id>", QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
            System.exit(2);
        }
        RunnerConfig config = deploymentId != null
            ? DeploymentConfigLoader.load(deploymentId)
            : RunnerConfig.load(configPath);
        // P1-01: a second runner for the same instance must never start. The OS
        // lock is released automatically if the process dies.
        String lockInstanceId = System.getProperty("qf.instance.id",
            "deploy-" + config.strategyId());
        String runDir = System.getenv("QF_RUN_DIR");
        String effectiveRunDir = runDir == null || runDir.isBlank()
            ? deployEnvironment.dataRoot().resolve("run").toString()
            : runDir;
        InstanceLock instanceLock = InstanceLock.acquire(InstanceLock.lockPath(
            effectiveRunDir, lockInstanceId));
        try {
            instanceLock.writePidFile();
        } catch (java.io.IOException ignored) {
            // The lock alone already prevents a duplicate runner.
        }
        Runtime.getRuntime().addShutdownHook(new Thread(instanceLock::close, "qf-runner-lock"));
        java.util.concurrent.atomic.AtomicReference<String> configFingerprint =
            new java.util.concurrent.atomic.AtomicReference<>(config.fingerprint());
        java.util.concurrent.atomic.AtomicReference<String> loadedVersion =
            new java.util.concurrent.atomic.AtomicReference<>(config.version());
        java.util.concurrent.atomic.AtomicReference<String> pendingVersion =
            new java.util.concurrent.atomic.AtomicReference<>("");
        if ("futures_pair".equals(config.strategyType())) {
            PairSpreadRunner.run(config);
            return;
        }
        if ("vol_reversion".equals(config.strategyType())) {
            VolRevRunner.run(config);
            return;
        }
        ControlPlaneClient controlPlane = new ControlPlaneClient(config);
        String runtimeInstanceId = System.getProperty("qf.instance.id",
            "deploy-" + config.strategyId());
        controlPlane.reportHotState(runtimeInstanceId, config.strategyId(),
            config.version(), "", config.fingerprint(), "UP");
        MarketDataProvider marketData = MarketDataProviderFactory.create(config, controlPlane);
        OrderGateway orderGateway = OrderGatewayFactory.create(config, controlPlane);
        ConcurrentLinkedQueue<TradeEnvelope> liveFills = new ConcurrentLinkedQueue<>();
        AeronVenueExecutionPort executionPort = null;
        if (orderGateway instanceof AeronOrderGateway aeronGateway) {
            aeronGateway.setFatalHandler(error -> {
                log.error("[runner] fatal execution event; halting to protect position book", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), error);
                Runtime.getRuntime().halt(70);
            });
            String venueId = config.get("counterpartyId", "");
            String accountId = config.get("accountId", "");
            if (!venueId.isBlank() && !accountId.isBlank()) {
                executionPort = new AeronVenueExecutionPort(aeronGateway, venueId, accountId);
                executionPort.subscribe(venueId, new VenuePorts.ExecutionSink() {
                    @Override
                    public void onOrderUpdate(OrderUpdateEnvelope update) {
                        // Order state remains owned by AeronOrderGateway.
                    }

                    @Override
                    public void onTrade(TradeEnvelope trade) {
                        if (config.strategyId().equals(trade.strategyKey())) {
                            liveFills.add(trade);
                        }
                    }
                });
            }
        }
        ControlPlaneClient.DeploymentState initial = controlPlane.deploymentState();
        AtomicReference<ControlPlaneClient.DeploymentState> deployment =
            new AtomicReference<>(initial);
        AtomicReference<Map<String, Object>> commonConfig =
            new AtomicReference<>(Map.of());
        RunnerMetrics metrics = new RunnerMetrics(config.strategyId());
        AtomicBoolean stateRunning = new AtomicBoolean(true);
        Thread statePoller = new Thread(() -> {
            long lastMetricsPost = System.currentTimeMillis();
            while (stateRunning.get() && !Thread.currentThread().isInterrupted()) {
                try {
                    ControlPlaneClient.DeploymentState next = controlPlane.deploymentState();
                    if (!"UNKNOWN".equals(next.status())) {
                        deployment.set(next);
                    }
                    commonConfig.set(controlPlane.commonRuntimeConfig());
                    long now = System.currentTimeMillis();
                    if (now - lastMetricsPost > 30_000) {
                        controlPlane.runnerMetrics(metrics.snapshot());
                        lastMetricsPost = now;
                    }
                } catch (Exception ex) {
                    log.error("[runner] state refresh failed", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), ex);
                }
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "qf-runner-state");
        statePoller.setDaemon(true);
        statePoller.start();

        Portfolio portfolio = new Portfolio(config.initialCash());
        StrategyPnlPublisher pnlPublisher = config.aeronDir() == null || config.aeronDir().isBlank()
            ? null : new StrategyPnlPublisher(config.aeronDir());
        Strategy strategy;
        try {
            strategy = StrategyFactory.create(config);
        } catch (RuntimeException ex) {
            // Aeron client threads are already alive at this point, so a thrown
            // exception would leave a half-started runner behind. Exit hard so
            // the agent sees a dead process and reports the real error.
            log.error("[runner] invalid strategy config: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
            System.exit(2);
            return;
        }
        RuntimeEngine engine = new RuntimeEngine(portfolio, List.of(), List.of(strategy),
            new ModeAwareOrderSink(controlPlane, orderGateway, metrics, deployment,
                commonConfig, config.orderThrottleMillis()));
        engine.start();

        log.info("[runner] strategy={} type={} ors={} controlPlane={} deployment={}", config.strategyId(), config.strategyType(), config.orsId(), config.controlPlaneUrl(), initial.status(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));

        Map<String, MarketDataMessage> lastTicks = new ConcurrentHashMap<>();

        // P0-06b: detection on its own thread; submission stays on this thread
        // because the Aeron publication has a single writer.
        CloseoutGuard closeout = new CloseoutGuard(config.strategyId(), orderGateway,
            () -> {
                Object setting = commonConfig.get().get("closeout_before_end_minutes");
                return setting instanceof Number number ? number.intValue() : 3;
            },
            id -> {
                MarketDataMessage message = lastTicks.get(id);
                if (message == null || message.bidPrices().length == 0
                    || message.askPrices().length == 0) {
                    return null;
                }
                return new CloseoutGuard.Quote(message.bidPrices()[0], message.askPrices()[0]);
            });
        closeout.start();
        long nextCloseoutSnapshot = 0;
        AtomicBoolean draining = new AtomicBoolean();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            draining.set(true);
            drain(orderGateway, lastTicks, config);
            engine.stop();
        }, "qf-runner-drain"));

        Map<String, Long> lastTimestamp = new HashMap<>();
        long nextPositionRefresh = 0;
        long nextPairState = 0;
        long nextMetricsLog = 0;
        long nextPnlPublish = 0;
        long nextConfigCheck = 0;
        Path killFile = Path.of(config.localKillFile());
        while (!Thread.currentThread().isInterrupted()) {
            try {
                if (java.nio.file.Files.exists(killFile)) {
                    log.error("[runner] local kill switch engaged: {}", killFile, QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
                    draining.set(true);
                    drain(orderGateway, lastTicks, config);
                    break;
                }
                long now = System.currentTimeMillis();
                if (deploymentId != null && now >= nextConfigCheck) {
                    nextConfigCheck = now + 5_000;
                    try {
                        RunnerConfig next = DeploymentConfigLoader.load(deploymentId);
                        if (!next.fingerprint().equals(configFingerprint.get())) {
                            // Publish the pending version before building the new
                            // strategy so the management panel can show it.
                            pendingVersion.set(next.version());
                            controlPlane.reportHotState(runtimeInstanceId, next.strategyId(),
                                loadedVersion.get(), next.version(), next.fingerprint(), "PENDING");
                            Strategy replacement = StrategyFactory.create(next);
                            // Build first, then cancel the old generation's working
                            // orders before swapping; otherwise the new strategy can
                            // inherit ghost exposure.
                            cancelWorkingOrders(orderGateway);
                            // Build first, then swap under the engine lock. The old
                            // strategy is stopped and the new one starts in memory.
                            engine.replaceStrategies(List.of(replacement));
                            configFingerprint.set(next.fingerprint());
                            loadedVersion.set(next.version());
                            pendingVersion.set("");
                            log.info("[runner] hot-swapped strategy={} version={}", next.strategyId(), next.version(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
                        }
                        // Retry visibility every 5s; this also repairs a missed POST
                        // during control-plane restart.
                        controlPlane.reportHotState(runtimeInstanceId, config.strategyId(),
                            loadedVersion.get(), pendingVersion.get(),
                            configFingerprint.get(), pendingVersion.get().isBlank() ? "UP" : "PENDING");
                    } catch (Exception ex) {
                        log.error("[runner] hot reload failed; keeping current strategy", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), ex);
                    }
                }
                if (now >= nextPositionRefresh) {
                    refreshPositions(portfolio, orderGateway);
                    nextPositionRefresh = now + config.positionRefreshMillis();
                }
                drainLiveFills(portfolio, liveFills);
                if (strategy instanceof FuturesPairStrategy pair && now >= nextPairState) {
                    controlPlane.updatePairState(pair.snapshot(), deployment.get().status());
                    nextPairState = now + 2000;
                }
                for (ControlPlaneClient.Tick tick : marketData.ticks()) {
                    // P1-13: latency is measured from local receipt, not from the
                    // exchange clock (which adds venue skew and network delay).
                    long receivedNanos = System.nanoTime();
                    if (tick.instrumentId() == null || tick.instrumentId().isBlank()) {
                        continue;
                    }
                    long previous = lastTimestamp.getOrDefault(tick.instrumentId(), 0L);
                    if (tick.timestampMs() <= previous) {
                        continue;
                    }
                    if (tick.timestampMs() > 0
                        && System.currentTimeMillis() - tick.timestampMs() > config.maxTickAgeMillis()) {
                        continue;
                    }
                    lastTimestamp.put(tick.instrumentId(), tick.timestampMs());
                    MarketDataMessage message = toMessage(tick);
                    lastTicks.put(tick.instrumentId(), message);
                    portfolio.mark(tick.instrumentId(), tick.lastPrice());
                    metrics.beginDecision();
                    engine.onMarketData(message);
                    metrics.recordTickToDecision(receivedNanos);
                }
                // P0-06b: the guard thread decides; this loop only publishes a
                // position snapshot once per second and drains queued closeouts.
                if (now >= nextCloseoutSnapshot) {
                    nextCloseoutSnapshot = now + 1000;
                    closeout.updatePositions(
                        new java.util.ArrayList<>(portfolio.snapshot().values()));
                }
                closeout.drain();
                if (pnlPublisher != null && now >= nextPnlPublish) {
                    ControlPlaneClient.DeploymentState state = deployment.get();
                    pnlPublisher.publish(config.strategyId(), controlPlane.accountId(),
                        orderGateway.counterpartyId(), state.deploymentId(),
                        state.generation(), config.getLong("orderEpoch", 0), portfolio,
                        orderGateway::exchangeFor);
                    nextPnlPublish = now + 1000;
                }
                metrics.recordQueueDepth(orderGateway.queueDepth());
                metrics.recordBackpressure(orderGateway.backpressureCount());
                metrics.recordControlPlaneLag(orderGateway.controlPlaneLagMs());
                if (now >= nextMetricsLog) {
                    metrics.log();
                    nextMetricsLog = now + 30_000;
                }
                long sleepNanos = config.loopSleepNanos();
                if (sleepNanos > 0) {
                    java.util.concurrent.locks.LockSupport.parkNanos(sleepNanos);
                } else {
                    Thread.sleep(config.loopSleepMillis());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                log.error("[runner] {} {}", Instant.now(), (ex.getMessage() == null ? ex.toString() : ex.getMessage()), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
                Thread.sleep(Math.max(500, config.pollMillis()));
            }
        }
        stateRunning.set(false);
        statePoller.interrupt();
        engine.stop();
        marketData.close();
        if (executionPort != null) executionPort.close();
        orderGateway.close();
        if (pnlPublisher != null) pnlPublisher.close();
        closeout.close();
    }

    /**
     * Generic drain for strategies that use RuntimeRunnerMain: cancel working
     * orders, flatten every net position at the last known bid/ask, and wait
     * for flat before the agent force-kills the process.
     */
    private static void drain(OrderGateway orderGateway,
                              Map<String, MarketDataMessage> lastTicks,
                              RunnerConfig config) {
        long deadline = System.currentTimeMillis() + config.drainTimeoutMillis();
        long lastOrderAt = 0;
        try {
            while (System.currentTimeMillis() < deadline) {
                List<Map<String, Object>> openOrders;
                List<ControlPlaneClient.Position> positions;
                try {
                    openOrders = orderGateway.openOrders();
                    positions = orderGateway.positions();
                } catch (RuntimeException unknown) {
                    // P0-08: a failed position query is UNKNOWN, not flat. Keep
                    // draining until the deadline instead of exiting with a
                    // possibly naked position.
                    log.error("[runner] drain state unknown, not flat: {}", unknown.getMessage(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
                    Thread.sleep(500);
                    continue;
                }
                if (!openOrders.isEmpty()) {
                    for (Map<String, Object> order : openOrders) {
                        Object id = order.get("client_order_id");
                        if (id instanceof Number number) orderGateway.cancel(number.longValue());
                    }
                    Thread.sleep(200);
                    continue;
                }
                boolean flat = positions.stream().allMatch(position -> position.netQty() == 0);
                if (flat) {
                    log.info("[runner] drain complete strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
                    return;
                }
                if (System.currentTimeMillis() - lastOrderAt < 1000) {
                    Thread.sleep(200);
                    continue;
                }
                for (ControlPlaneClient.Position position : positions) {
                    if (position.netQty() == 0) continue;
                    MarketDataMessage tick = lastTicks.get(position.instrumentId());
                    if (tick == null || tick.bidPrices().length == 0 || tick.askPrices().length == 0) {
                        continue;
                    }
                    boolean sell = position.netQty() > 0;
                    double price = sell ? tick.bidPrices()[0] : tick.askPrices()[0];
                    if (price <= 0) continue;
                    Side side = sell ? Side.SELL : Side.BUY;
                    orderGateway.submit(new OrderIntent(config.strategyId(), position.instrumentId(),
                        side, orderGateway.alignPrice(position.instrumentId(), side, price),
                        Math.abs(position.netQty()), false, TimeInForce.FAK, "CLOSE"));
                }
                lastOrderAt = System.currentTimeMillis();
                Thread.sleep(250);
            }
            log.error("[runner] drain timeout strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
        } catch (Exception ex) {
            log.error("[runner] drain failed", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), ex);
        }
    }

    private static void cancelWorkingOrders(OrderGateway gateway) {
        for (Map<String, Object> order : gateway.openOrders()) {
            Object id = order.get("client_order_id");
            if (id instanceof Number number && number.longValue() > 0) {
                gateway.cancel(number.longValue());
            }
        }
    }

    /**
     * Applies fills on the strategy thread. The Venue Port listener only
     * enqueues; Portfolio remains single-threaded.
     */
    private static void drainLiveFills(Portfolio portfolio,
                                       ConcurrentLinkedQueue<TradeEnvelope> fills) {
        TradeEnvelope trade;
        while ((trade = fills.poll()) != null) {
            Side side = "SELL".equalsIgnoreCase(trade.side()) ? Side.SELL : Side.BUY;
            portfolio.applyFill(trade.instrumentId(), side, trade.price(), trade.qty(), trade.fee());
        }
    }

    private static void refreshPositions(Portfolio portfolio, OrderGateway orderGateway) {
        // Bootstrap only. Once the event path has applied a fill, the
        // gateway/venue snapshot must not overwrite the decision ledger:
        // doing so would double-apply a fill that is also queued in liveFills.
        boolean hasOpenPosition = portfolio.snapshot().values().stream()
            .anyMatch(position -> position.netQty() != 0);
        if (hasOpenPosition) {
            return;
        }
        try {
            List<ControlPlaneClient.Position> positions = orderGateway.positions();
            for (ControlPlaneClient.Position position : positions) {
                portfolio.replacePosition(position.instrumentId(), position.netQty(), position.avgPrice());
            }
        } catch (Exception ex) {
            log.error("[runner] position bootstrap failed", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), ex);
        }
    }

    private static MarketDataMessage toMessage(ControlPlaneClient.Tick tick) {
        double bid = tick.bidPrice() > 0 ? tick.bidPrice() : tick.lastPrice();
        double ask = tick.askPrice() > 0 ? tick.askPrice() : tick.lastPrice();
        return new MarketDataMessage(
            tick.instrumentId(),
            tick.timestampMs() * 1_000_000L,
            tick.lastPrice(),
            0,
            0,
            depthPrices(tick.bidPrices(), bid, 5),
            depthQtys(tick.bidQtys(), Math.max(0, tick.bidQty()), 5),
            depthPrices(tick.askPrices(), ask, 5),
            depthQtys(tick.askQtys(), Math.max(0, tick.askQty()), 5),
            "simulated".equals(tick.source()) || "fixed".equals(tick.source())
        );
    }

    private static double[] depthPrices(double[] values, double fallback, int depth) {
        double[] out = new double[depth];
        for (int i = 0; i < depth; i++) {
            out[i] = values != null && i < values.length && values[i] > 0 ? values[i]
                : (i == 0 ? fallback : 0);
        }
        return out;
    }

    private static int[] depthQtys(int[] values, int fallback, int depth) {
        int[] out = new int[depth];
        for (int i = 0; i < depth; i++) {
            out[i] = values != null && i < values.length ? Math.max(0, values[i])
                : (i == 0 ? fallback : 0);
        }
        return out;
    }

    private static final class ModeAwareOrderSink implements OrderSink {
        private final ControlPlaneClient client;
        private final OrderGateway orderGateway;
        private final RunnerMetrics metrics;
        private final AtomicReference<ControlPlaneClient.DeploymentState> deployment;
        private final AtomicReference<Map<String, Object>> commonConfig;
        private final long throttleMillis;
        private final Map<String, Long> lastSent = new ConcurrentHashMap<>();
        private final java.util.concurrent.BlockingQueue<Runnable> alerts =
            new java.util.concurrent.LinkedBlockingQueue<>(1000);

        private ModeAwareOrderSink(ControlPlaneClient client,
                                   OrderGateway orderGateway,
                                   RunnerMetrics metrics,
                                   AtomicReference<ControlPlaneClient.DeploymentState> deployment,
                                   AtomicReference<Map<String, Object>> commonConfig,
                                   long throttleMillis) {
            this.client = client;
            this.orderGateway = orderGateway;
            this.metrics = metrics;
            this.deployment = deployment;
            this.commonConfig = commonConfig;
            this.throttleMillis = throttleMillis;
            Thread alertThread = new Thread(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        alerts.take().run();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }, "qf-runner-alerts");
            alertThread.setDaemon(true);
            alertThread.start();
        }

        @Override
        public void send(OrderIntent intent) {
            String status = deployment.get().status();
            OrderIntent sized = withCommonSize(intent);
            if ("ACTIVE".equals(status)) {
                if (!throttled("ORDER:" + intent.instrumentId() + ":" + intent.side())) {
                    try {
                        long orderStart = System.nanoTime();
                        orderGateway.submit(sized);
                        metrics.recordOrder(orderStart);
                    } catch (Exception ex) {
                        String message = ex.getMessage() == null ? "" : ex.getMessage();
                        if (message.startsWith("reconciliation gate is not passed")) {
                            if (!throttled("RECON:" + intent.instrumentId() + ":" + intent.side(),
                                    30_000L)) {
                                log.warn("[runner] order rejected: {}", message, QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
                            }
                        } else {
                            log.error("[runner] order rejected", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), ex);
                        }
                    }
                }
                return;
            }
            if ("INACTIVE".equals(status)) {
                String key = "ALERT:" + intent.instrumentId() + ":" + intent.side()
                    + ":" + intent.price();
                if (!throttled(key)) {
                    alerts.offer(() -> {
                        try {
                            client.alert(sized, "INACTIVE strategy trigger");
                        } catch (Exception ex) {
                            log.error("[runner] alert rejected", QuantLinkLog.event("fin.runner.system.runtime_runner_main"), ex);
                        }
                    });
                }
                return;
            }
            log.info("[runner] intent ignored: deployment={} instrument={}", status, intent.instrumentId(), QuantLinkLog.event("fin.runner.system.runtime_runner_main"));
        }

        private OrderIntent withCommonSize(OrderIntent intent) {
            Map<String, Object> config = commonConfig.get();
            int size = intValue(config.get("size"), intent.qty());
            int maxSize = intValue(config.get("max_size"), size);
            if (maxSize > 0 && size > maxSize) size = maxSize;
            if (size <= 0) size = intent.qty();
            if (size == intent.qty()) return intent;
            return new OrderIntent(intent.strategyId(), intent.instrumentId(), intent.side(),
                intent.price(), size, intent.market(), intent.timeInForce(), intent.offset());
        }

        private static int intValue(Object value, int fallback) {
            return value instanceof Number number ? number.intValue() : fallback;
        }

        private boolean throttled(String key) {
            return throttled(key, throttleMillis);
        }

        private boolean throttled(String key, long minMillis) {
            long now = System.currentTimeMillis();
            Long previous = lastSent.get(key);
            if (previous != null && now - previous < Math.max(minMillis, throttleMillis)) {
                return true;
            }
            lastSent.put(key, now);
            return false;
        }
    }
}
