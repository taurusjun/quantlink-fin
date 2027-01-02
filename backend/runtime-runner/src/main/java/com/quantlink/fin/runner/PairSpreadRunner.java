package com.quantlink.fin.runner;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.LocalDateTime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dedicated two-leg pair runner.
 *
 * The runner owns the pair order book: passive leg1 DAY order, cancel/replace,
 * FAK leg2 hedge, pair exit, AVG_SPREAD_AWAY close and end-of-day closeout.
 * It is deliberately separate from the generic single-instrument RuntimeEngine.
 */
public final class PairSpreadRunner {
    private static final Logger log = LoggerFactory.getLogger(PairSpreadRunner.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RunnerConfig config;
    private final ControlPlaneClient client;
    private final MarketDataProvider marketData;
    private final OrderGateway orderGateway;
    private final RunnerMetrics metrics;
    private final StrategyPnlPublisher pnlPublisher;
    private long nextPnlPublish;
    private String leg1;
    private String leg2;
    private double priceRatio;
    private double tickSize;
    private double leg1TickSize;
    private double leg2TickSize;
    private double alpha;
    private double entrySpread;
    private double exitSpread;
    private double removeSpread;
    private double avgSpreadAway;
    private double beginPlace;
    private double longPlace;
    private double shortPlace;
    private double beginRemove;
    private double longRemove;
    private double shortRemove;
    private int orderQty;
    private int bidSize;
    private int askSize;
    private int maxSize = 16;
    private int bidMaxSize;
    private int askMaxSize;
    private int maxPairPosition;
    private int maxQuoteLevel = 1;
    private int supportingOrders = 1;
    private int absPosThres;
    private double slopTicks;
    private double hedgeSizeRatio = 1;
    private double hedgeThres;
    private long cooldownMillis;
    private int closeoutBeforeEndMinutes = 3;
    private int aggressiveBeforeEndMinutes = 1;
    private List<TradingSession> leg1Sessions = List.of();
    private List<TradingSession> leg2Sessions = List.of();

    private double avg;
    private boolean initialized;
    private volatile String mode = "UNKNOWN";
    private volatile long lastMdWarnMs;
    private volatile boolean stateRunning = true;
    private long configGeneration = -1;
    private volatile int lastPairPosition;
    private Thread stateThread;
    private String closedSessionKey = "";
    private String aggressiveClosedSessionKey = "";
    private final Map<Integer, Leg1Order> leg1Orders = new ConcurrentHashMap<>();
    private long hedgeOrderId;
    private long lastActionAt;
    private long lastCloseAt;
    private boolean alertLatched;
    private boolean trading247;
    private volatile String loadedVersion;
    private volatile Map<String, Object> pendingState = Map.of();
    private long lastMetricTickTimestampNanos;
    private final ConcurrentLinkedQueue<PendingAlert> pendingAlerts = new ConcurrentLinkedQueue<>();
    private final Map<String, Long> lastAlertAt = new ConcurrentHashMap<>();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final CountDownLatch drainDone = new CountDownLatch(1);
    private final long drainTimeoutMillis;
    private volatile ControlPlaneClient.Tick lastT1;
    private volatile ControlPlaneClient.Tick lastT2;
    private volatile long lastDrainOrderAt;
    private volatile long lastReconciliationAlertAt;

    private record PendingAlert(OrderIntent intent, String reason) {
    }

    record TradingSession(String type, LocalTime start, LocalTime end) {
    }

    record Leg1Order(long id, String side, double price) {
    }

    private PairSpreadRunner(RunnerConfig config) {
        this(config, new ControlPlaneClient(config));
    }

    private PairSpreadRunner(RunnerConfig config, ControlPlaneClient client) {
        this.config = config;
        this.client = client;
        this.marketData = MarketDataProviderFactory.create(config, client);
        this.orderGateway = OrderGatewayFactory.create(config, client);
        this.metrics = new RunnerMetrics(config.strategyId());
        this.pnlPublisher = config.aeronDir() == null || config.aeronDir().isBlank()
            ? null : new StrategyPnlPublisher(config.aeronDir());
        this.leg1 = config.get("leg1", "");
        this.leg2 = config.get("leg2", "");
        this.priceRatio = config.getDouble("priceRatio", 1);
        this.tickSize = config.getDouble("tickSize", 1);
        this.leg1TickSize = this.tickSize;
        this.leg2TickSize = this.tickSize;
        this.alpha = config.getDouble("alpha", 0.0000240672);
        this.entrySpread = config.getDouble("entrySpread", 0.2);
        this.exitSpread = config.getDouble("exitSpread", 0.1);
        this.removeSpread = config.getDouble("removeSpread", Math.max(exitSpread, entrySpread / 2));
        this.avgSpreadAway = config.getDouble("avgSpreadAway", 60);
        this.beginPlace = this.entrySpread;
        this.longPlace = this.entrySpread;
        this.shortPlace = this.entrySpread;
        this.beginRemove = this.removeSpread;
        this.longRemove = this.removeSpread;
        this.shortRemove = this.removeSpread;
        this.orderQty = config.getInt("orderQty", 1);
        this.bidSize = this.orderQty;
        this.askSize = this.orderQty;
        this.maxPairPosition = config.getInt("maxPairPosition", 1);
        this.bidMaxSize = this.maxPairPosition;
        this.askMaxSize = this.maxPairPosition;
        this.slopTicks = config.getDouble("slopTicks", 0.5);
        this.cooldownMillis = config.getLong("cooldownMillis", 3000);
        this.avg = config.getDouble("dailyInitAvg", 0);
        this.initialized = avg != 0;
        this.drainTimeoutMillis = Math.max(1_000,
            config.getLong("drainTimeoutMillis", 120_000));
        this.trading247 = config.getBoolean("trading247", false);
        this.loadedVersion = config.version();
    }

    public static void run(RunnerConfig config) throws Exception {
        PairSpreadRunner runner = new PairSpreadRunner(config);
        Thread drainHook = new Thread(runner::drainOnShutdown, "qf-pair-drain");
        Runtime.getRuntime().addShutdownHook(drainHook);
        try {
            runner.refreshConfig();
            runner.client.reportHotState(
                config.get("instanceId", "deploy-" + config.strategyId()),
                config.strategyId(), config.version(), "", config.fingerprint(), "UP");
            runner.mode = runner.client.deploymentState().status();
            runner.startStatePoller();
            runner.loop();
        } finally {
            runner.draining.set(true);
            try {
                if (Thread.currentThread() != drainHook) {
                    Runtime.getRuntime().removeShutdownHook(drainHook);
                }
            } catch (IllegalStateException ignored) {
                // JVM is already shutting down; the hook owns the remaining drain.
            }
            if (drainHook.isAlive()) {
                runner.drainDone.await(runner.drainTimeoutMillis + 5_000, TimeUnit.MILLISECONDS);
            }
            runner.stopStatePoller();
            runner.marketData.close();
            runner.orderGateway.close();
            if (runner.pnlPublisher != null) runner.pnlPublisher.close();
        }
    }

    /**
     * trading's squareoff semantics: stop new orders, cancel working orders,
     * flatten net positions, and only then let the process exit. The agent gives
     * this hook a bounded grace period; it is not a fixed kill timeout.
     */
    private void drainOnShutdown() {
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        mode = "DRAINING";
        stateRunning = false;
        if (stateThread != null) {
            stateThread.interrupt();
        }
        long deadline = System.currentTimeMillis() + drainTimeoutMillis;
        log.info("[pair] drain start strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        try {
            while (System.currentTimeMillis() < deadline) {
                if (drainStep()) {
                    log.info("[pair] drain complete strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                    return;
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            log.error("[pair] drain timeout strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        } catch (Exception ex) {
            log.error("[pair] drain failed", QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
        } finally {
            drainDone.countDown();
        }
    }

    private boolean drainStep() {
        List<Map<String, Object>> openOrders = orderGateway.openOrders();
        if (!openOrders.isEmpty()) {
            cancelAll(openOrders);
            return false;
        }
        List<ControlPlaneClient.Position> positions = orderGateway.positions();
        int leg1Net = net(positions, leg1);
        int leg2Net = net(positions, leg2);
        if (leg1Net == 0 && leg2Net == 0) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - lastDrainOrderAt < 1_000) {
            return false;
        }
        ControlPlaneClient.Tick t1 = currentTick(leg1, lastT1);
        ControlPlaneClient.Tick t2 = currentTick(leg2, lastT2);
        boolean submitted = false;
        if (leg1Net != 0 && t1 != null) {
            submitted |= flatten(leg1, leg1Net, t1);
        }
        if (leg2Net != 0 && t2 != null) {
            submitted |= flatten(leg2, leg2Net, t2);
        }
        if (leg1Net != 0 && t1 == null) {
            log.error("[pair] drain cannot flatten {}: no tick", leg1, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        }
        if (leg2Net != 0 && t2 == null) {
            log.error("[pair] drain cannot flatten {}: no tick", leg2, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        }
        if (submitted) {
            lastDrainOrderAt = now;
        }
        return false;
    }

    private ControlPlaneClient.Tick currentTick(String instrument, ControlPlaneClient.Tick last) {
        try {
            for (ControlPlaneClient.Tick tick : marketData.ticks()) {
                if (instrument.equals(tick.instrumentId())) {
                    return tick;
                }
            }
        } catch (Exception ex) {
            log.error("[pair] drain tick failed", QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
        }
        return last;
    }

    private boolean flatten(String instrument, int net, ControlPlaneClient.Tick tick) {
        double price = net > 0 ? tick.bidPrice() : tick.askPrice();
        if (price <= 0) {
            log.error("[pair] drain skipped {}: no executable {}", instrument, (net > 0 ? "bid" : "ask"), QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
            return false;
        }
        Long id = submit(instrument, net > 0 ? Side.SELL : Side.BUY, price,
            Math.abs(net), "CLOSE", TimeInForce.FAK);
        return id != null;
    }

    private void startStatePoller() {
        long refreshMillis = config.getLong("deploymentRefreshMillis", 2000);
        stateThread = new Thread(() -> {
            long lastMetricsLog = System.currentTimeMillis();
            long nextConfigCheck = 0;
            while (stateRunning && !Thread.currentThread().isInterrupted()) {
                try {
                    long checkNow = System.currentTimeMillis();
                    if (checkNow >= nextConfigCheck) {
                        nextConfigCheck = checkNow + 5_000;
                        String rawDeploymentId = config.get("deploymentId", "");
                        if (!rawDeploymentId.isBlank()) {
                            try {
                                RunnerConfig next = DeploymentConfigLoader.load(
                                    Long.parseLong(rawDeploymentId));
                                if (!next.version().equals(loadedVersion)) {
                                    String instanceId = config.get("instanceId",
                                        "deploy-" + config.strategyId());
                                    client.reportHotState(instanceId, config.strategyId(),
                                        loadedVersion, next.version(), next.fingerprint(), "PENDING");
                                    // Pair parameters are refreshed from the control
                                    // plane; no process restart is required.
                                    refreshConfig();
                                    loadedVersion = next.version();
                                    client.reportHotState(instanceId, config.strategyId(),
                                        loadedVersion, "", next.fingerprint(), "UP");
                                    log.info("[pair] hot-loaded version={}", loadedVersion, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                                }
                            } catch (Exception ignored) {
                                // Keep running the current in-memory version.
                            }
                        }
                    }
                    ControlPlaneClient.DeploymentState next = client.deploymentState();
                    // A control-plane failure is not a strategy stop signal. Keep
                    // the last known-good deployment lease; the local risk
                    // snapshot will fail closed after its own TTL.
                    if (!"UNKNOWN".equals(next.status())) {
                        mode = next.status();
                    }
                    if (next.generation() > 0 && next.generation() != configGeneration) {
                        if (lastPairPosition == 0) {
                            refreshConfig();
                            configGeneration = next.generation();
                            log.info("[pair] config generation {} loaded at flat position", configGeneration, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                        } else {
                            log.warn("[pair] config generation {} deferred until flat; current pairPosition={}", next.generation(), lastPairPosition, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                        }
                    }
                    Map<String, Object> state = pendingState;
                    if (state != null && !state.isEmpty()) {
                        client.updatePairState(state);
                    }
                    PendingAlert alert;
                    while ((alert = pendingAlerts.poll()) != null) {
                        client.alert(alert.intent(), alert.reason());
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastMetricsLog > 30_000) {
                        metrics.log();
                        client.runnerMetrics(metrics.snapshot());
                        lastMetricsLog = now;
                    }
                } catch (Exception ex) {
                    log.error("[pair] state refresh failed", QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
                }
                try {
                    Thread.sleep(refreshMillis);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "qf-pair-state");
        stateThread.setDaemon(true);
        stateThread.start();
    }

    private void stopStatePoller() {
        stateRunning = false;
        if (stateThread != null) {
            stateThread.interrupt();
        }
    }

    private void loop() throws Exception {
        log.info("[pair] strategy={} leg1={} leg2={} ors={}", config.strategyId(), leg1, leg2, config.orsId(), QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        Path killFile = Path.of(config.localKillFile());
        while (!Thread.currentThread().isInterrupted() && !draining.get()) {
            try {
                if (Files.exists(killFile)) {
                    log.error("[pair] local kill switch engaged: {}", killFile, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                    drainOnShutdown();
                    Thread.currentThread().interrupt();
                    break;
                }
                tick();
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
                log.error("[pair]", QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
                Thread.sleep(Math.max(500, config.pollMillis()));
            }
        }
    }

    private void refreshConfig() {
        try {
            Map<String, Object> remote = client.pairRuntimeConfig();
            if (remote == null || remote.isEmpty()) {
                return;
            }
            leg1 = str(remote.get("leg1"), leg1);
            leg2 = str(remote.get("leg2"), leg2);
            priceRatio = num(remote.get("price_ratio"), priceRatio);
            tickSize = num(remote.get("tick_size"), tickSize);
            leg1TickSize = num(remote.get("leg1_tick_size"), tickSize);
            leg2TickSize = num(remote.get("leg2_tick_size"), tickSize);
            if (leg1TickSize <= 0) leg1TickSize = tickSize;
            if (leg2TickSize <= 0) leg2TickSize = tickSize;
            alpha = num(remote.get("alpha"), alpha);
            avgSpreadAway = num(remote.get("avg_spread_away"), avgSpreadAway);
            entrySpread = num(remote.get("entry_spread"), entrySpread);
            exitSpread = num(remote.get("exit_spread"), exitSpread);
            removeSpread = num(remote.get("remove_spread"), removeSpread);
            orderQty = integer(remote.get("order_qty"), orderQty);
            maxSize = integer(remote.get("max_size"), maxSize);
            bidSize = integer(remote.get("bid_size"), bidSize);
            askSize = integer(remote.get("ask_size"), askSize);
            bidMaxSize = integer(remote.get("bid_max_size"), bidMaxSize);
            askMaxSize = integer(remote.get("ask_max_size"), askMaxSize);
            maxQuoteLevel = integer(remote.get("max_quote_level"), maxQuoteLevel);
            supportingOrders = integer(remote.get("supporting_orders"), supportingOrders);
            if (maxSize > 0 && orderQty > maxSize) {
                orderQty = maxSize;
            }
            if (bidSize <= 0) bidSize = orderQty;
            if (askSize <= 0) askSize = orderQty;
            maxPairPosition = integer(remote.get("max_pair_position"), maxPairPosition);
            if (bidMaxSize <= 0) bidMaxSize = maxPairPosition;
            if (askMaxSize <= 0) askMaxSize = maxPairPosition;
            slopTicks = num(remote.get("slop_ticks"), slopTicks);
            hedgeSizeRatio = num(remote.get("hedge_size_ratio"), hedgeSizeRatio);
            Object advancedJson = remote.get("advanced_json");
            if (advancedJson instanceof String text && !text.isBlank()) {
                try {
                    Map<?, ?> advanced = JSON.readValue(text, Map.class);
                    beginPlace = num(advanced.get("beginPlace"), beginPlace);
                    longPlace = num(advanced.get("longPlace"), longPlace);
                    shortPlace = num(advanced.get("shortPlace"), shortPlace);
                    beginRemove = num(advanced.get("beginRemove"), beginRemove);
                    longRemove = num(advanced.get("longRemove"), longRemove);
                    shortRemove = num(advanced.get("shortRemove"), shortRemove);
                    hedgeSizeRatio = num(advanced.get("hedgeSizeRatio"), hedgeSizeRatio);
                    hedgeThres = num(advanced.get("hedgeThres"), hedgeThres);
                    absPosThres = integer(advanced.get("absposThres"), absPosThres);
                } catch (Exception ignored) {
                    // keep previous value on malformed legacy JSON
                }
            }
            if (hedgeSizeRatio <= 0) hedgeSizeRatio = 1;
            cooldownMillis = (long) num(remote.get("cooldown_millis"), cooldownMillis);
            closeoutBeforeEndMinutes = integer(remote.get("closeout_before_end_minutes"),
                closeoutBeforeEndMinutes);
            aggressiveBeforeEndMinutes = integer(remote.get("aggressive_before_end_minutes"),
                aggressiveBeforeEndMinutes);
            leg1Sessions = parseSessions(remote.get("leg1_sessions"), leg1Sessions);
            leg2Sessions = parseSessions(remote.get("leg2_sessions"), leg2Sessions);
            Object daily = remote.get("dailyState");
            if (daily instanceof Map<?, ?> state) {
                double avgPx = num(state.get("avg_px"), 0);
                if (avgPx != 0 && !initialized) {
                    avg = avgPx;
                    initialized = true;
                }
            }
            Object fees = remote.get("fees");
            if (fees instanceof List<?> list) {
                boolean leg1Fee = list.stream().anyMatch(row -> row instanceof Map<?, ?> map
                    && leg1.equals(String.valueOf(map.get("instrument_id"))));
                boolean leg2Fee = list.stream().anyMatch(row -> row instanceof Map<?, ?> map
                    && leg2.equals(String.valueOf(map.get("instrument_id"))));
                if (!leg1Fee || !leg2Fee) {
                    log.error("[pair] fee config missing for {} / {}", leg1, leg2, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                }
            }
        } catch (Exception ex) {
            log.error("[pair] runtime config refresh failed", QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
        }
    }

    private static List<TradingSession> parseSessions(Object value, List<TradingSession> fallback) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return fallback;
        }
        List<TradingSession> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) continue;
            LocalTime start = parseTime(map.get("start_time"));
            LocalTime end = parseTime(map.get("end_time"));
            if (start == null || end == null) continue;
            out.add(new TradingSession(str(map.get("session_type"), ""), start, end));
        }
        return out.isEmpty() ? fallback : out;
    }

    private static LocalTime parseTime(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        try {
            String text = String.valueOf(value);
            return LocalTime.parse(text.substring(0, 5));
        } catch (Exception ex) {
            return null;
        }
    }

    private static String str(Object value, String fallback) {
        return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value);
    }

    private static double num(Object value, double fallback) {
        if (value instanceof Number n) return n.doubleValue();
        try {
            return value == null ? fallback : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static int integer(Object value, int fallback) {
        return (int) num(value, fallback);
    }

    private void tick() throws Exception {
        if (draining.get()) {
            return;
        }
        List<ControlPlaneClient.Tick> ticks = marketData.ticks();
        Map<String, ControlPlaneClient.Tick> byInstrument = new HashMap<>();
        for (ControlPlaneClient.Tick tick : ticks) {
            byInstrument.put(tick.instrumentId(), tick);
        }
        ControlPlaneClient.Tick t1 = byInstrument.get(leg1);
        ControlPlaneClient.Tick t2 = byInstrument.get(leg2);
        if (t1 == null || t2 == null || t1.bidPrice() <= 0 || t1.askPrice() <= 0
            || t2.bidPrice() <= 0 || t2.askPrice() <= 0) {
            long now = System.currentTimeMillis();
            if (now - lastMdWarnMs > 5_000) {
                lastMdWarnMs = now;
                String t1Text = t1 == null ? "null" : String.format("%s/%s", t1.bidPrice(), t1.askPrice());
                String t2Text = t2 == null ? "null" : String.format("%s/%s", t2.bidPrice(), t2.askPrice());
                log.warn("[pair] MD incomplete leg1={} leg2={} available={} t1={} t2={}",
                    leg1, leg2, byInstrument.keySet(), t1Text, t2Text, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
            }
            return;
        }
        lastT1 = t1;
        lastT2 = t2;
        metrics.beginDecision();
        long tickTimestampNanos = Math.max(t1.timestampMs(), t2.timestampMs()) * 1_000_000L;
        List<ControlPlaneClient.Position> positions = orderGateway.positions();
        int leg1Net = net(positions, leg1);
        int leg2Net = net(positions, leg2);
        int longPair = Math.max(0, Math.min(leg1Net, -leg2Net));
        int shortPair = Math.max(0, Math.min(-leg1Net, leg2Net));
        int pairPosition = pairPosition(leg1Net, leg2Net);
        int unpairedQty = leg1Net + (int) Math.round(hedgeSizeRatio * leg2Net);

        double mid1 = (t1.bidPrice() + t1.askPrice()) / 2;
        double mid2 = (t2.bidPrice() + t2.askPrice()) / 2;
        double spread = mid1 - priceRatio * mid2;
        double longSpread = t1.askPrice() - priceRatio * t2.bidPrice();
        double shortSpread = t1.bidPrice() - priceRatio * t2.askPrice();
        if (tickTimestampNanos > lastMetricTickTimestampNanos) {
            lastMetricTickTimestampNanos = tickTimestampNanos;
            metrics.recordTickToDecision(tickTimestampNanos);
        }
        Thresholds thresholds = thresholds(leg1Net);
        if (!initialized) {
            avg = spread;
            initialized = true;
        } else {
            avg = (1 - alpha) * avg + alpha * spread;
        }

        List<Map<String, Object>> openOrders = orderGateway.openOrders();
        long newestTickMs = Math.max(t1.timestampMs(), t2.timestampMs());
        if (newestTickMs > 0 && System.currentTimeMillis() - newestTickMs > config.maxTickAgeMillis()) {
            if (!openOrders.isEmpty()) cancelAll(openOrders);
            return;
        }
        metrics.recordQueueDepth(openOrders.size());
        metrics.recordBackpressure(orderGateway.backpressureCount());
        metrics.recordControlPlaneLag(orderGateway.controlPlaneLagMs());
        leg1Orders.entrySet().removeIf(entry ->
            openOrders.stream().noneMatch(order -> id(order) == entry.getValue().id()));
        if (hedgeOrderId != 0 && openOrders.stream().noneMatch(o -> id(o) == hedgeOrderId)) {
            hedgeOrderId = 0;
        }

        lastPairPosition = pairPosition;
        publishState(t1, t2, leg1Net, leg2Net, pairPosition, unpairedQty,
            spread, openOrders.size());
        publishPnl(positions, t1, t2);

        if (!"ACTIVE".equals(mode) && !"INACTIVE".equals(mode)) {
            cancelAll(openOrders);
            return;
        }
        if ("ACTIVE".equals(mode) && pairPosition == 0 && unpairedQty != 0
            && System.currentTimeMillis() - lastActionAt >= cooldownMillis) {
            boolean flattened = false;
            if (leg1Net != 0) flattened |= flatten(leg1, leg1Net, t1);
            if (leg2Net != 0) flattened |= flatten(leg2, leg2Net, t2);
            if (flattened) {
                lastActionAt = System.currentTimeMillis();
                log.error("[pair] unpaired residual leg1={} leg2={}; sent flatten", leg1Net, leg2Net, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
                return;
            }
        }

        LocalTime nowTime = LocalTime.now(ZONE);
        TradingSession session = trading247 ? null : activeSession(nowTime);
        if (!trading247 && session == null) {
            if (!openOrders.isEmpty()) {
                cancelAll(openOrders);
            }
            return;
        }
        LocalDateTime nowDateTime = LocalDateTime.now(ZONE);
        LocalDate sessionDate = session == null ? LocalDate.now(ZONE)
            : sessionStartDate(session, nowTime, LocalDate.now(ZONE));
        LocalDateTime sessionEnd = session == null ? nowDateTime.plusYears(1)
            : sessionEnd(session, nowTime);
        String sessionKey = session == null ? "" : session.type() + ":" + sessionDate;
        boolean closeout = !trading247 && !nowDateTime.isBefore(
            sessionEnd.minusMinutes(closeoutBeforeEndMinutes))
            && !sessionKey.equals(closedSessionKey);
        boolean aggressiveClose = !trading247 && !nowDateTime.isBefore(
            sessionEnd.minusMinutes(aggressiveBeforeEndMinutes))
            && !sessionKey.equals(aggressiveClosedSessionKey);
        boolean shock = Math.abs(spread - avg) > tickSize * avgSpreadAway;
        boolean sessionClosed = !trading247 && sessionKey.equals(closedSessionKey);
        if (closeout || aggressiveClose || shock) {
            cancelAll(openOrders);
            if (pairPosition != 0 && !"INACTIVE".equals(mode)) {
                closePair(t1, t2, pairPosition > 0, Math.abs(pairPosition));
                lastCloseAt = System.currentTimeMillis();
            }
            if (closeout) {
                closedSessionKey = sessionKey;
            }
            if (aggressiveClose) {
                aggressiveClosedSessionKey = sessionKey;
                closedSessionKey = sessionKey;
            }
            if ("INACTIVE".equals(mode) && shock) {
                alert(t1, longPair > 0 || shortPair > 0 ? "AVG_SPREAD_AWAY" : "PAIR risk", spread);
            }
            return;
        }

        if (sessionClosed) {
            if (!openOrders.isEmpty()) {
                cancelAll(openOrders);
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (now < lastActionAt) {
            return;
        }

        if ("INACTIVE".equals(mode)) {
            boolean trigger = pairPosition == 0 && leg1Net == 0 && leg2Net == 0
                && leg1Orders.isEmpty()
                && (longSpread < avg - beginPlace || shortSpread > avg + beginPlace);
            if (!trigger) {
                // Re-arm only after the spread returns inside the entry band.
                alertLatched = false;
            } else if (!alertLatched) {
                alert(t1, "PAIR spread trigger", spread);
                alertLatched = true;
                lastActionAt = now + Math.max(30_000, cooldownMillis);
            }
            return;
        }

        // Closing state: retry toward flat if a previous close did not fill.
        if (pairPosition != 0 && now - lastCloseAt > 10_000
            && (longPair > 0 ? spread >= avg - exitSpread : spread <= avg + exitSpread)) {
            closePair(t1, t2, longPair > 0, Math.abs(pairPosition));
            lastCloseAt = now;
            return;
        }

        // Hedge residual leg1 exposure with leg2 FAK.
        double hedgeDr = hedgeSizeRatio > 0
            ? leg1Net / hedgeSizeRatio + leg2Net
            : leg1Net + leg2Net;
        if (leg1Net != 0 && hedgeOrderId == 0 && Math.abs(hedgeDr) >= hedgeThres
            && Math.abs(hedgeDr) > 0) {
            boolean sellLeg2 = hedgeDr > 0;
            Side side = sellLeg2 ? Side.SELL : Side.BUY;
            double price = sellLeg2
                ? t2.bidPrice() - slopTicks * leg2TickSize
                : t2.askPrice() + slopTicks * leg2TickSize;
            double absDr = Math.abs(hedgeDr);
            int hedgeQty = absDr - Math.floor(absDr) > hedgeThres
                ? (int) Math.ceil(absDr)
                : (int) Math.floor(absDr);
            hedgeQty = sized(Math.max(1, hedgeQty));
            Long id = submit(leg2, side, price, hedgeQty, "OPEN", TimeInForce.FAK);
            if (id != null) {
                hedgeOrderId = id;
                lastActionAt = now + cooldownMillis;
            }
            return;
        }

        if (pairPosition != 0) {
            boolean longPairNow = longPair > 0;
            boolean exit = longPairNow ? spread >= avg - exitSpread : spread <= avg + exitSpread;
            if (exit) {
                closePair(t1, t2, longPairNow, Math.abs(pairPosition));
                lastCloseAt = now;
            }
            return;
        }

        // Passive leg1 multi-level quoting; leg2 waits for leg1 fill.
        if (leg1Net == 0 && leg2Net == 0 && pairPosition == 0
            && leg1Orders.size() < Math.max(1, supportingOrders)) {
            int levels = Math.max(1, maxQuoteLevel);
            for (int level = 0; level < levels; level++) {
                if (leg1Orders.containsKey(level)) continue;
                double levelLongSpread = t1.askPrice(level) - priceRatio * t2.bidPrice();
                double levelShortSpread = t1.bidPrice(level) - priceRatio * t2.askPrice();
                if (levelLongSpread < avg - thresholds.bidPlace() && leg1Net < bidMaxSize
                    && (absPosThres <= 0 || Math.abs(leg1Net) < absPosThres)) {
                    double price = alignPrice(t1.bidPrice(level), Side.BUY, leg1TickSize);
                    Long id = submit(leg1, Side.BUY, price, entrySize(bidSize), "OPEN", TimeInForce.DAY);
                    if (id != null) {
                        leg1Orders.put(level, new Leg1Order(id, "B", price));
                        lastActionAt = now + cooldownMillis;
                    }
                    break;
                }
                if (levelShortSpread > avg + thresholds.askPlace() && -leg1Net < askMaxSize
                    && (absPosThres <= 0 || Math.abs(leg1Net) < absPosThres)) {
                    double price = alignPrice(t1.askPrice(level), Side.SELL, leg1TickSize);
                    Long id = submit(leg1, Side.SELL, price, entrySize(askSize), "OPEN", TimeInForce.DAY);
                    if (id != null) {
                        leg1Orders.put(level, new Leg1Order(id, "S", price));
                        lastActionAt = now + cooldownMillis;
                    }
                    break;
                }
            }
            return;
        }

        // Cancel/replace passive leg1 when the spread is no longer attractive.
        for (Map.Entry<Integer, Leg1Order> entry : new ArrayList<>(leg1Orders.entrySet())) {
            int level = entry.getKey();
            Leg1Order order = entry.getValue();
            double levelLongSpread = t1.askPrice(level) - priceRatio * t2.bidPrice();
            double levelShortSpread = t1.bidPrice(level) - priceRatio * t2.askPrice();
            boolean remove = "B".equals(order.side())
                ? levelLongSpread > avg - thresholds.bidRemove()
                : levelShortSpread < avg + thresholds.askRemove();
            if (remove) {
                cancel(order.id());
                leg1Orders.remove(level);
                lastActionAt = now + cooldownMillis;
            }
        }
    }

    private void closePair(ControlPlaneClient.Tick t1, ControlPlaneClient.Tick t2,
                           boolean wasLong, int qty) {
        if (wasLong) {
            Long id1 = submit(leg1, Side.SELL, t1.bidPrice(), qty, "CLOSE", TimeInForce.FAK);
            Long id2 = submit(leg2, Side.BUY, t2.askPrice(), qty, "CLOSE", TimeInForce.FAK);
            id1 = retryClose(id1, leg1, Side.SELL, t1.bidPrice(), qty);
            id2 = retryClose(id2, leg2, Side.BUY, t2.askPrice(), qty);
            if (id1 != null || id2 != null) lastCloseAt = System.currentTimeMillis();
        } else {
            Long id1 = submit(leg1, Side.BUY, t1.askPrice(), qty, "CLOSE", TimeInForce.FAK);
            Long id2 = submit(leg2, Side.SELL, t2.bidPrice(), qty, "CLOSE", TimeInForce.FAK);
            id1 = retryClose(id1, leg1, Side.BUY, t1.askPrice(), qty);
            id2 = retryClose(id2, leg2, Side.SELL, t2.bidPrice(), qty);
            if (id1 != null || id2 != null) lastCloseAt = System.currentTimeMillis();
        }
    }

    /**
     * A pair close must not leave a naked leg. Retry only the failed leg; the
     * successfully closed leg is already flat and must not be reversed.
     */
    private Long retryClose(Long id, String instrument, Side side, double price, int qty) {
        if (id != null) return id;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
            id = submit(instrument, side, price, qty, "CLOSE", TimeInForce.FAK);
            if (id != null) return id;
        }
        log.error("[pair] close leg failed after retries: {} side={}", instrument, side, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        return null;
    }

    private TradingSession activeSession(LocalTime now) {
        TradingSession first = firstActive(leg1Sessions, now);
        TradingSession second = firstActive(leg2Sessions, now);
        // A pair is only tradeable while both legs are inside their sessions.
        // If one leg is closed, the pair is closed: no new entry and no hedge.
        if (first == null || second == null) {
            return null;
        }
        LocalDateTime firstEnd = sessionEnd(first, now);
        LocalDateTime secondEnd = sessionEnd(second, now);
        return firstEnd.isBefore(secondEnd) ? first : second;
    }

    private static LocalDateTime sessionEnd(TradingSession session, LocalTime now) {
        LocalDate sessionDate = sessionStartDate(session, now, LocalDate.now(ZONE));
        return LocalDateTime.of(sessionDate.plusDays(
            session.end().isAfter(session.start()) ? 0 : 1), session.end());
    }

    static TradingSession firstActive(List<TradingSession> sessions, LocalTime now) {
        for (TradingSession session : sessions) {
            boolean overnight = !session.end().isAfter(session.start());
            boolean active = overnight
                ? (!now.isBefore(session.start()) || !now.isAfter(session.end()))
                : (!now.isBefore(session.start()) && !now.isAfter(session.end()));
            if (active) return session;
        }
        return null;
    }

    static LocalDate sessionStartDate(TradingSession session, LocalTime now, LocalDate today) {
        boolean overnight = !session.end().isAfter(session.start());
        if (overnight && !now.isAfter(session.end())) {
            return today.minusDays(1);
        }
        return today;
    }

    private Long submit(String instrument, Side side, double price, int qty,
                        String offset, TimeInForce tif) {
        try {
            double instrumentTick = instrument.equals(leg2) ? leg2TickSize : leg1TickSize;
            double alignedPrice = alignPrice(price, side, instrumentTick);
            long orderStart = System.nanoTime();
            Long id = orderGateway.submit(new OrderIntent(
                config.strategyId(), instrument, side, alignedPrice, qty, false, tif, offset));
            metrics.recordOrder(orderStart);
            return id;
        } catch (Exception ex) {
            String message = String.valueOf(ex.getMessage());
            if (message.contains("reconciliation gate")) {
                long now = System.currentTimeMillis();
                if (now - lastReconciliationAlertAt < 30_000) {
                    return null;
                }
                lastReconciliationAlertAt = now;
                log.warn("[pair] submit rejected: {}", message, QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
            } else {
                log.error("[pair] submit failed {}", instrument, QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
            }
            alert(instrument, side, price, "PAIR order rejected: " + message, 0);
            return null;
        }
    }

    /**
     * Keep generated prices on a valid instrument tick. A slop such as 0.5
     * ticks is valid for 0.5-tick instruments but not for 1-tick futures.
     */
    static double alignPrice(double price, Side side, double tick) {
        if (tick <= 0) return price;
        double steps = price / tick;
        double aligned = side == Side.BUY
            ? Math.ceil(steps - 1e-9)
            : Math.floor(steps + 1e-9);
        double out = aligned * tick;
        return out > 0 ? out : tick;
    }

    private void alert(ControlPlaneClient.Tick tick, String reason, double spread) {
        alert(tick.instrumentId(), spread > 0 ? Side.BUY : Side.SELL,
            spread > 0 ? tick.askPrice() : tick.bidPrice(), reason,
            Math.max(1, orderQty));
    }

    private void alert(String instrument, Side side, double price, String reason, int qty) {
        long now = System.currentTimeMillis();
        long previous = lastAlertAt.getOrDefault(reason, 0L);
        if (now - previous < 30_000) return;
        lastAlertAt.put(reason, now);
        pendingAlerts.add(new PendingAlert(new OrderIntent(config.strategyId(), instrument, side,
            price, Math.max(1, qty), false, TimeInForce.DAY), reason));
    }

    private void cancelAll(List<Map<String, Object>> openOrders) {
        for (Map<String, Object> order : openOrders) {
            long id = id(order);
            if (id != 0) cancel(id);
        }
        leg1Orders.clear();
        hedgeOrderId = 0;
    }

    private void cancel(long id) {
        try {
            orderGateway.cancel(id);
        } catch (Exception ex) {
            log.error("[pair] cancel failed {}", id, QuantLinkLog.event("fin.runner.system.pair_spread_runner"), ex);
        }
    }

    private void publishPnl(List<ControlPlaneClient.Position> positions,
                            ControlPlaneClient.Tick t1, ControlPlaneClient.Tick t2) {
        if (pnlPublisher == null) return;
        long now = System.currentTimeMillis();
        if (now < nextPnlPublish) return;
        try {
            Portfolio portfolio = new Portfolio(0);
            for (ControlPlaneClient.Position position : positions) {
                // A pair strategy owns only its two legs. Account-level
                // positions (e.g. an unrelated au position) must never leak
                // into strategy PnL and make it permanently unmarked.
                if (!leg1.equals(position.instrumentId()) && !leg2.equals(position.instrumentId())) {
                    continue;
                }
                portfolio.replacePosition(position.instrumentId(),
                    position.netQty(), position.avgPrice());
            }
            portfolio.mark(leg1, t1.lastPrice());
            portfolio.mark(leg2, t2.lastPrice());
            ControlPlaneClient.DeploymentState state = client.deploymentState();
            pnlPublisher.publish(config.strategyId(), client.accountId(),
                orderGateway.counterpartyId(), state.deploymentId(), state.generation(),
                config.getLong("orderEpoch", 0), portfolio, orderGateway::exchangeFor);
            nextPnlPublish = now + 1000;
        } catch (Exception ex) {
            log.warn("[pair] PnL publish failed: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.system.pair_spread_runner"));
        }
    }

    private void publishState(ControlPlaneClient.Tick t1, ControlPlaneClient.Tick t2,
                              int leg1Net, int leg2Net, int pairPosition, int unpairedQty,
                              double spread, int openOrders) {
        Map<String, Object> state = new HashMap<>();
        state.put("leg1", leg1);
        state.put("leg2", leg2);
        state.put("priceRatio", priceRatio);
        state.put("spread", spread);
        state.put("avgSpread", avg);
        state.put("leg1Bid", t1.bidPrice());
        state.put("leg1Ask", t1.askPrice());
        state.put("leg2Bid", t2.bidPrice());
        state.put("leg2Ask", t2.askPrice());
        state.put("leg1Net", leg1Net);
        state.put("leg2Net", leg2Net);
        state.put("pairPosition", pairPosition);
        state.put("unpairedQty", unpairedQty);
        state.put("entrySpread", entrySpread);
        state.put("exitSpread", exitSpread);
        state.put("avgSpreadAway", avgSpreadAway);
        state.put("tickSize", tickSize);
        state.put("mode", mode);
        state.put("entryPending", !leg1Orders.isEmpty());
        String entrySide = leg1Orders.values().stream().map(Leg1Order::side).findFirst().orElse("");
        state.put("entrySide", "B".equals(entrySide) ? "LONG"
            : "S".equals(entrySide) ? "SHORT" : "");
        state.put("alertLatched", alertLatched);
        state.put("openOrders", openOrders);
        pendingState = state;
    }

    static int pairPosition(int leg1Net, int leg2Net) {
        int longPair = Math.max(0, Math.min(leg1Net, -leg2Net));
        int shortPair = Math.max(0, Math.min(-leg1Net, leg2Net));
        return longPair > 0 ? longPair : -shortPair;
    }

    private record Thresholds(double bidPlace, double askPlace,
                              double bidRemove, double askRemove) {
    }

    private Thresholds thresholds(int netPos) {
        int maxPos = Math.max(1, maxPairPosition);
        double bidPlace = beginPlace;
        double askPlace = beginPlace;
        double bidRemove = beginRemove;
        double askRemove = beginRemove;
        double longPlaceDiff = longPlace - beginPlace;
        double shortPlaceDiff = beginPlace - shortPlace;
        double longRemoveDiff = longRemove - beginRemove;
        double shortRemoveDiff = beginRemove - shortRemove;
        if (netPos > 0) {
            bidPlace = beginPlace + longPlaceDiff * netPos / maxPos;
            askPlace = beginPlace - shortPlaceDiff * netPos / maxPos;
            bidRemove = beginRemove + longRemoveDiff * netPos / maxPos;
            askRemove = beginRemove - shortRemoveDiff * netPos / maxPos;
        } else if (netPos < 0) {
            bidPlace = beginPlace + shortPlaceDiff * netPos / maxPos;
            askPlace = beginPlace - longPlaceDiff * netPos / maxPos;
            bidRemove = beginRemove + shortRemoveDiff * netPos / maxPos;
            askRemove = beginRemove - longRemoveDiff * netPos / maxPos;
        }
        return new Thresholds(bidPlace, askPlace, bidRemove, askRemove);
    }

    private int sized(int requested) {
        int size = Math.max(1, requested);
        if (maxSize > 0) size = Math.min(size, maxSize);
        return size;
    }

    private int entrySize(int requested) {
        return Math.min(sized(requested), Math.max(1, maxPairPosition));
    }

    private static int net(List<ControlPlaneClient.Position> positions, String instrument) {
        return positions.stream()
            .filter(position -> instrument.equals(position.instrumentId()))
            .mapToInt(ControlPlaneClient.Position::netQty)
            .findFirst().orElse(0);
    }

    private static long id(Map<String, Object> order) {
        Object value = order.get("client_order_id");
        return value instanceof Number number ? number.longValue()
            : value == null ? 0 : Long.parseLong(String.valueOf(value));
    }

    private static int qtyFrom(double spread) {
        return Math.max(1, (int) Math.abs(spread));
    }
}
