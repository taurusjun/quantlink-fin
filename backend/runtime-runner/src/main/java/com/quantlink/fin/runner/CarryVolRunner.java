package com.quantlink.fin.runner;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.carry.CarryCurveModel;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Band;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Contract;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Expiry;
import com.quantlink.fin.runtime.carry.CarryCurveModel.ExpiryParams;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Input;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Option;
import com.quantlink.fin.runtime.carry.CarryCurveModel.OurQuote;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Quote;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * Dedicated runner of the carry volatility desk ({@code carry_vol}).
 *
 * <p>The strategy thread turns the Aeron market data into a valuation snapshot
 * four times a second and, when auto-quoting is enabled and the deployment is
 * ACTIVE, keeps quotes at the buy cap / sell floor. A separate state thread
 * publishes the latest snapshot to the control plane once a second, so no HTTP
 * ever runs on the strategy loop. The management plane only stores and forwards
 * what is published here.</p>
 */
public final class CarryVolRunner {
    private static final Logger log = LoggerFactory.getLogger(CarryVolRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long SNAPSHOT_INTERVAL_MS = 250;
    private static final long STATE_INTERVAL_MS = 1000;
    private static final long VERSION_CHECK_MS = 5_000;
    private static final long INSTRUMENT_REFRESH_MS = 60_000;
    private static final long QUOTE_INTERVAL_MS = 1_000;
    private static final long ALERT_INTERVAL_MS = 60_000;
    private static final long BAND_MAX_AGE_DAYS = 5;
    /** Quotes drift less than this are left alone instead of being replaced. */
    private static final double QUOTE_TOLERANCE_TICKS = 2;

    private final RunnerConfig config;
    private final ControlPlaneClient client;
    private final MarketDataProvider marketData;
    private final OrderGateway orderGateway;
    private final RunnerMetrics metrics;
    private final StrategyPnlPublisher pnlPublisher;
    private final String instanceId;
    private final long drainTimeoutMillis;

    private volatile CarryConfig carry;
    private String carryJson;
    private volatile String loadedVersion;
    private volatile String mode = "UNKNOWN";
    private volatile ControlPlaneClient.DeploymentState deployment =
        new ControlPlaneClient.DeploymentState("UNKNOWN", 0, 0);
    private volatile Map<String, Object> snapshot = Map.of();
    private volatile Map<Integer, Band> bands = Map.of();
    private volatile Map<Integer, Draft> drafts = Map.of();
    private volatile Set<String> watched = Set.of();

    /** Option chains per expiry; rebuilt on the state thread and swapped in whole. */
    private volatile Map<Integer, Map<String, Option>> chains = Map.of();
    private final Map<String, ControlPlaneClient.Tick> latest = new ConcurrentHashMap<>();
    private final Map<String, Long> lastAlertAt = new ConcurrentHashMap<>();
    private final Map<String, Long> lastWarnAt = new ConcurrentHashMap<>();
    private final AtomicLong revision = new AtomicLong();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final CountDownLatch drainDone = new CountDownLatch(1);
    private volatile boolean stateRunning = true;
    private Thread stateThread;

    private record Draft(int expiry, String hash, ExpiryParams params) {
    }

    private CarryVolRunner(RunnerConfig config) {
        this.config = config;
        this.client = new ControlPlaneClient(config);
        this.carryJson = config.get("carryConfig", "");
        this.carry = CarryConfig.parse(carryJson);
        this.loadedVersion = config.version();
        this.instanceId = config.get("instanceId", "deploy-" + config.strategyId());
        this.drainTimeoutMillis = config.drainTimeoutMillis();
        this.marketData = MarketDataProviderFactory.create(config, client);
        this.orderGateway = OrderGatewayFactory.create(config, client);
        this.metrics = new RunnerMetrics(config.strategyId());
        this.pnlPublisher = config.aeronDir() == null || config.aeronDir().isBlank()
            ? null : new StrategyPnlPublisher(config.aeronDir());
    }

    public static void run(RunnerConfig config) throws Exception {
        CarryVolRunner runner = new CarryVolRunner(config);
        Thread drainHook = new Thread(runner::drainOnShutdown, "qf-carry-drain");
        Runtime.getRuntime().addShutdownHook(drainHook);
        try {
            runner.loadInstruments();
            runner.client.reportHotState(runner.instanceId, config.strategyId(),
                runner.loadedVersion, "", config.fingerprint(), "UP");
            runner.mode = runner.client.deploymentState().status();
            runner.startStateThread();
            log.info("[carry] strategy={} product={} expiries={} autoQuote={} ors={} deployment={}", config.strategyId(), runner.carry.product(), runner.carry.expiries().size(), runner.carry.autoQuote(), config.orsId(), runner.mode, QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
            runner.loop();
        } finally {
            runner.draining.set(true);
            runner.stateRunning = false;
            if (runner.stateThread != null) runner.stateThread.interrupt();
            try {
                Runtime.getRuntime().removeShutdownHook(drainHook);
            } catch (IllegalStateException ignored) {
                // The JVM is already shutting down; the hook owns the drain.
            }
            if (drainHook.isAlive()) {
                runner.drainDone.await(runner.drainTimeoutMillis + 5_000, TimeUnit.MILLISECONDS);
            } else {
                runner.drainOnShutdown();
            }
            runner.marketData.close();
            runner.orderGateway.close();
            if (runner.pnlPublisher != null) runner.pnlPublisher.close();
        }
    }

    /** Stop quoting, cancel working orders and flatten before the process exits. */
    private void drainOnShutdown() {
        if (!draining.compareAndSet(false, true)) return;
        stateRunning = false;
        if (stateThread != null) stateThread.interrupt();
        long deadline = System.currentTimeMillis() + drainTimeoutMillis;
        long lastOrderAt = 0;
        log.info("[carry] drain start strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
        try {
            while (System.currentTimeMillis() < deadline) {
                List<Map<String, Object>> open = orderGateway.openOrders();
                if (!open.isEmpty()) {
                    open.forEach(this::cancel);
                    Thread.sleep(200);
                    continue;
                }
                List<ControlPlaneClient.Position> positions = orderGateway.positions();
                boolean flat = positions.stream().allMatch(position -> position.netQty() == 0);
                if (flat) {
                    log.info("[carry] drain complete strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
                    return;
                }
                if (System.currentTimeMillis() - lastOrderAt < 1000) {
                    Thread.sleep(200);
                    continue;
                }
                for (ControlPlaneClient.Position position : positions) {
                    if (position.netQty() == 0) continue;
                    ControlPlaneClient.Tick tick = latest.get(position.instrumentId());
                    double price = tick == null ? 0
                        : position.netQty() > 0 ? tick.bidPrice() : tick.askPrice();
                    if (price <= 0) continue;
                    Side side = position.netQty() > 0 ? Side.SELL : Side.BUY;
                    orderGateway.submit(new OrderIntent(config.strategyId(),
                        position.instrumentId(), side,
                        orderGateway.alignPrice(position.instrumentId(), side, price),
                        Math.abs(position.netQty()), false, TimeInForce.FAK, "CLOSE"));
                }
                lastOrderAt = System.currentTimeMillis();
                Thread.sleep(250);
            }
            log.error("[carry] drain timeout strategy={}", config.strategyId(), QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.error("[carry] drain failed", QuantLinkLog.event("fin.runner.system.carry_vol_runner"), ex);
        } finally {
            drainDone.countDown();
        }
    }

    private void startStateThread() {
        stateThread = new Thread(() -> {
            long nextVersionCheck = 0;
            long nextInstruments = System.currentTimeMillis() + INSTRUMENT_REFRESH_MS;
            long lastMetrics = 0;
            while (stateRunning && !Thread.currentThread().isInterrupted()) {
                try {
                    long now = System.currentTimeMillis();
                    ControlPlaneClient.DeploymentState next = client.deploymentState();
                    // A control-plane failure is not a stop signal: keep the last
                    // known-good deployment state.
                    if (!"UNKNOWN".equals(next.status())) {
                        deployment = next;
                        mode = next.status();
                    }
                    if (now >= nextVersionCheck) {
                        nextVersionCheck = now + VERSION_CHECK_MS;
                        reloadIfChanged();
                    }
                    if (now >= nextInstruments) {
                        nextInstruments = now + INSTRUMENT_REFRESH_MS;
                        refreshInstruments();
                    }
                    refreshRuntimeInputs();
                    Map<String, Object> current = snapshot;
                    if (!current.isEmpty()) {
                        client.publishCarryState(JSON.writeValueAsString(current));
                    }
                    if (!carry.autoQuote()) publishAlerts(current);
                    if (now - lastMetrics > 30_000) {
                        lastMetrics = now;
                        metrics.log();
                        client.runnerMetrics(metrics.snapshot());
                    }
                } catch (Exception ex) {
                    log.error("[carry] state refresh failed", QuantLinkLog.event("fin.runner.system.carry_vol_runner"), ex);
                }
                try {
                    Thread.sleep(STATE_INTERVAL_MS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "qf-carry-state");
        stateThread.setDaemon(true);
        stateThread.start();
    }

    private void loop() throws Exception {
        Path killFile = Path.of(config.localKillFile());
        long nextSnapshot = 0;
        long nextQuote = 0;
        long nextPnl = 0;
        while (!Thread.currentThread().isInterrupted() && !draining.get()) {
            try {
                if (Files.exists(killFile)) {
                    log.error("[carry] local kill switch engaged: {}", killFile, QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
                    drainOnShutdown();
                    break;
                }
                long now = System.currentTimeMillis();
                ingest(now);
                if (now >= nextSnapshot) {
                    nextSnapshot = now + SNAPSHOT_INTERVAL_MS;
                    snapshot = buildSnapshot(now);
                }
                if (now >= nextQuote) {
                    nextQuote = now + QUOTE_INTERVAL_MS;
                    if (carry.autoQuote() && "ACTIVE".equals(mode)) {
                        manageQuotes();
                    } else {
                        cancelWorkingQuotes();
                    }
                }
                if (now >= nextPnl) {
                    nextPnl = now + STATE_INTERVAL_MS;
                    publishPnl();
                }
                long sleepNanos = config.loopSleepNanos();
                if (sleepNanos > 0) {
                    LockSupport.parkNanos(sleepNanos);
                } else {
                    Thread.sleep(config.loopSleepMillis());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                log.error("[carry] {} {}", Instant.now(), ex, QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
                Thread.sleep(Math.max(500, config.pollMillis()));
            }
        }
    }

    private void ingest(long now) throws Exception {
        Set<String> relevant = watched;
        long receivedNanos = System.nanoTime();
        for (ControlPlaneClient.Tick tick : marketData.ticks()) {
            if (!relevant.contains(tick.instrumentId())) continue;
            long stamp = tick.timestampMs();
            if (stamp > 0 && now - stamp > config.maxTickAgeMillis()) continue;
            ControlPlaneClient.Tick previous = latest.get(tick.instrumentId());
            if (previous != null && stamp > 0 && previous.timestampMs() > stamp) continue;
            latest.put(tick.instrumentId(), tick);
            metrics.recordTickToDecision(receivedNanos);
        }
    }

    /** Periodic chain refresh on the state thread; a failure keeps the current chains. */
    private void refreshInstruments() {
        try {
            loadInstruments();
        } catch (Exception ex) {
            warnThrottled("instruments", "instrument refresh failed; keeping current chains: "
                + ex.getMessage());
        }
    }

    /** Reads the instrument master over HTTP: call it at startup or on the state thread only. */
    private void loadInstruments() throws Exception {
        Map<Integer, Map<String, Option>> next = new HashMap<>();
        for (CarryConfig.Expiry expiry : carry.expiries()) {
            next.put(expiry.expiry(), new TreeMap<>());
        }
        for (Map<String, Object> row : client.instruments()) {
            if (!"OPTION".equals(String.valueOf(row.get("instrument_type")))
                || Boolean.FALSE.equals(row.get("active"))) continue;
            Map<String, Option> chain = next.get((int) number(row.get("expiry")));
            if (chain == null) continue;
            boolean matched = carry.expiries().stream().anyMatch(expiry ->
                expiry.expiry() == (int) number(row.get("expiry"))
                    && expiry.underlyingId().equals(String.valueOf(row.get("underlying_id"))));
            if (!matched) continue;
            String callPut = String.valueOf(row.get("call_put")).toUpperCase();
            double strike = number(row.get("strike"));
            double tick = number(row.get("tick_size"));
            String id = String.valueOf(row.get("id"));
            if (strike <= 0 || tick <= 0 || !(callPut.startsWith("C") || callPut.startsWith("P"))) {
                continue;
            }
            chain.put(id, new Option(id, callPut.startsWith("C"), strike, tick));
        }
        Map<Integer, Map<String, Option>> published = new HashMap<>();
        next.forEach((expiry, chain) -> published.put(expiry, Collections.unmodifiableMap(chain)));
        chains = Map.copyOf(published);
        Set<String> ids = new HashSet<>();
        for (CarryConfig.Expiry expiry : carry.expiries()) {
            ids.add(expiry.underlyingId());
            ids.addAll(next.get(expiry.expiry()).keySet());
        }
        watched = Set.copyOf(ids);
        for (CarryConfig.Expiry expiry : carry.expiries()) {
            if (next.get(expiry.expiry()).isEmpty()) {
                warnThrottled("chain-" + expiry.expiry(), "no option contracts for underlying "
                    + expiry.underlyingId() + " expiry " + expiry.expiry());
            }
        }
    }

    private Map<String, Object> buildSnapshot(long now) {
        CarryConfig current = carry;
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("strategyId", config.strategyId());
        state.put("orsId", config.orsId());
        state.put("accountId", client.accountId());
        state.put("version", loadedVersion);
        state.put("revision", revision.incrementAndGet());
        state.put("asOf", Instant.now().toString());
        state.put("product", current.product());
        state.put("productName", current.productName());
        state.put("mode", current.autoQuote() ? "AUTO_QUOTE" : "CONFIRM");
        List<Expiry> expiries = new ArrayList<>();
        List<CarryCurveModel.DraftPreview> previews = new ArrayList<>();
        Map<String, Integer> positions = positions();
        Map<String, OurQuote> ours = ourQuotes();
        Map<Integer, Band> bandsNow = bands;
        Map<Integer, Draft> draftsNow = drafts;
        LocalDate today = LocalDate.now(ZONE);
        for (CarryConfig.Expiry expiry : current.expiries()) {
            Input input = input(expiry, now, today, positions, ours, bandsNow);
            Expiry view = CarryCurveModel.evaluate(input);
            expiries.add(view);
            Draft draft = draftsNow.get(expiry.expiry());
            if (draft != null) {
                previews.add(CarryCurveModel.preview(input, view, draft.hash(), draft.params()));
            }
        }
        state.put("expiries", List.copyOf(expiries));
        state.put("drafts", List.copyOf(previews));
        return Collections.unmodifiableMap(state);
    }

    private Input input(CarryConfig.Expiry expiry, long now, LocalDate today,
                        Map<String, Integer> positions, Map<String, OurQuote> ours,
                        Map<Integer, Band> bandsNow) {
        ControlPlaneClient.Tick underlying = latest.get(expiry.underlyingId());
        double bid = underlying == null ? 0 : underlying.bidPrice();
        double ask = underlying == null ? 0 : underlying.askPrice();
        double forward = bid > 0 && ask > 0 ? (bid + ask) / 2
            : underlying == null ? 0 : underlying.lastPrice();
        long age = underlying == null ? Long.MAX_VALUE / 2 : now - underlying.timestampMs();
        String expiryDate = CarryCurveModel.estimatedExpiryDate(expiry.expiry());
        long days = Math.max(0, ChronoUnit.DAYS.between(today, LocalDate.parse(expiryDate)));
        Map<String, Option> chain = chains.getOrDefault(expiry.expiry(), Map.of());
        Map<String, Quote> quotes = new LinkedHashMap<>();
        for (String instrumentId : chain.keySet()) {
            ControlPlaneClient.Tick tick = latest.get(instrumentId);
            if (tick == null) continue;
            quotes.put(instrumentId, new Quote(tick.bidPrice(), tick.askPrice(),
                tick.bidQty(), tick.askQty(), now - tick.timestampMs()));
        }
        Map<String, Integer> expiryPositions = new LinkedHashMap<>();
        for (String instrumentId : chain.keySet()) {
            if (positions.containsKey(instrumentId)) {
                expiryPositions.put(instrumentId, positions.get(instrumentId));
            }
        }
        if (positions.containsKey(expiry.underlyingId())) {
            expiryPositions.put(expiry.underlyingId(), positions.get(expiry.underlyingId()));
        }
        Map<String, OurQuote> expiryOurs = new LinkedHashMap<>();
        ours.forEach((instrumentId, quote) -> {
            if (chain.containsKey(instrumentId)) expiryOurs.put(instrumentId, quote);
        });
        return new Input(expiry.params(), expiry.underlyingId(), forward, bid, ask, age,
            days / 365.0, carry.rate(), bandsNow.getOrDefault(expiry.expiry(), Band.MISSING),
            carry.minQuotes(), carry.maxSpreadTicks(),
            List.copyOf(chain.values()), Map.copyOf(quotes), Map.copyOf(expiryPositions),
            Map.copyOf(expiryOurs));
    }

    /** A band older than {@link #BAND_MAX_AGE_DAYS} must not authorise opening. */
    static Band band(Map<String, Object> row, LocalDate today) {
        if (row == null) return Band.MISSING;
        double half = number(row.get("halfWidthVolPt"));
        double wing = number(row.get("wingHalfWidthVolPt"));
        if (half <= 0 || wing <= 0) return Band.MISSING;
        String status = CarryCurveModel.BAND_OK;
        try {
            LocalDate asOf = LocalDate.parse(String.valueOf(row.get("asOf")).substring(0, 10));
            if (ChronoUnit.DAYS.between(asOf, today) > BAND_MAX_AGE_DAYS) {
                status = CarryCurveModel.BAND_STALE;
            }
        } catch (RuntimeException ex) {
            status = CarryCurveModel.BAND_STALE;
        }
        return new Band(status, half, wing);
    }

    private void refreshRuntimeInputs() throws Exception {
        Map<String, Object> remote = client.carryRuntimeConfig();
        Map<Integer, Band> nextBands = new HashMap<>();
        Map<Integer, Draft> nextDrafts = new HashMap<>();
        if (remote != null) {
            for (Map<String, Object> row : rows(remote.get("bands"))) {
                nextBands.put((int) number(row.get("expiry")), band(row, LocalDate.now(ZONE)));
            }
            for (Map<String, Object> row : rows(remote.get("drafts"))) {
                int expiry = (int) number(row.get("expiry"));
                nextDrafts.put(expiry, new Draft(expiry, String.valueOf(row.get("draftHash")),
                    new ExpiryParams(expiry, number(row.get("pivotShiftVolPt")),
                        overrides(row.get("contracts")))));
            }
        }
        bands = Map.copyOf(nextBands);
        drafts = Map.copyOf(nextDrafts);
    }

    private static Map<String, CarryCurveModel.Override> overrides(Object value) {
        Map<String, CarryCurveModel.Override> out = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((id, override) -> {
                if (!(override instanceof Map<?, ?> fields)) return;
                out.put(String.valueOf(id), new CarryCurveModel.Override(
                    fields.get("thetaVolPt") instanceof Number theta ? theta.doubleValue() : null,
                    fields.get("bandWidthMult") instanceof Number mult ? mult.doubleValue() : null));
            });
        }
        return out;
    }

    private void reloadIfChanged() {
        String rawDeploymentId = config.get("deploymentId", "");
        if (rawDeploymentId.isBlank()) return;
        try {
            RunnerConfig next = DeploymentConfigLoader.load(Long.parseLong(rawDeploymentId));
            String nextJson = next.get("carryConfig", "");
            boolean sameParams = nextJson.equals(carryJson);
            if (sameParams && next.version().equals(loadedVersion)) return;
            // Build first: an invalid new version never takes the running one down.
            CarryConfig parsed = CarryConfig.parse(nextJson);
            client.reportHotState(instanceId, config.strategyId(), loadedVersion,
                next.version(), next.fingerprint(), "PENDING");
            carryJson = nextJson;
            carry = parsed;
            loadedVersion = next.version();
            if (!sameParams) loadInstruments();
            client.reportHotState(instanceId, config.strategyId(), loadedVersion, "",
                next.fingerprint(), "UP");
            log.info("[carry] hot-loaded version={} product={}", loadedVersion, parsed.product(), QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
        } catch (Exception ex) {
            log.error("[carry] hot reload failed; keeping current parameters", QuantLinkLog.event("fin.runner.system.carry_vol_runner"), ex);
        }
    }

    private Map<String, Integer> positions() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (ControlPlaneClient.Position position : orderGateway.positions()) {
            if (position.netQty() != 0) out.put(position.instrumentId(), position.netQty());
        }
        return out;
    }

    private Map<String, OurQuote> ourQuotes() {
        Map<String, OurQuote> out = new LinkedHashMap<>();
        for (Map<String,Object> order : orderGateway.openOrders()) {
            String instrumentId = String.valueOf(order.get("instrument_id"));
            double price = number(order.get("price"));
            int qty = (int) number(order.get("qty")) - (int) number(order.get("filled_qty"));
            if (price <= 0 || qty <= 0) continue;
            OurQuote base = out.getOrDefault(instrumentId, new OurQuote(0, 0, 0, 0));
            // Keep the best bid and the best ask of the strategy's working orders.
            out.put(instrumentId, "B".equals(String.valueOf(order.get("side")))
                ? new OurQuote(Math.max(base.bid(), price), qty, base.ask(), base.askQty())
                : new OurQuote(base.bid(), base.bidQty(),
                    base.ask() <= 0 ? price : Math.min(base.ask(), price), qty));
        }
        return out;
    }

    private void manageQuotes() {
        Map<String, Object> current = snapshot;
        List<Expiry> expiries = expiriesOf(current);
        if (expiries.isEmpty()) return;
        Map<String, List<Map<String, Object>>> open = openByInstrument();
        int max = carry.maxPositionPerContract();
        for (Expiry expiry : expiries) {
            for (Contract contract : expiry.contracts()) {
                List<Map<String, Object>> ours = open.getOrDefault(
                    contract.instrumentId(), List.of());
                boolean quoteable = expiry.openState() != null
                    && !CarryCurveModel.STATE_BLOCKED.equals(expiry.openState())
                    && contract.failedChecks().isEmpty()
                    && contract.buyCap() != null && contract.sellFloor() != null;
                if (!quoteable) {
                    ours.forEach(this::cancel);
                    continue;
                }
                int net = contract.netQty() == null ? 0 : contract.netQty();
                double tick = contract.tickSize() > 0 ? contract.tickSize() : 0.01;
                double desiredBid = floorTick(contract.buyCap(), tick);
                double desiredAsk = ceilTick(contract.sellFloor(), tick);
                manageSide(ours, "B", net < max && desiredBid < desiredAsk, desiredBid, contract, tick);
                manageSide(ours, "S", net > -max && desiredBid < desiredAsk, desiredAsk, contract, tick);
            }
        }
    }

    private void manageSide(List<Map<String, Object>> ours, String side, boolean want,
                            double desired, Contract contract, double tick) {
        List<Map<String, Object>> working = new ArrayList<>();
        for (Map<String, Object> order : ours) {
            if (side.equals(String.valueOf(order.get("side")))) working.add(order);
        }
        if (!want) {
            working.forEach(this::cancel);
            return;
        }
        if (working.size() == 1) {
            double price = number(working.get(0).get("price"));
            if (Math.abs(price - desired) < QUOTE_TOLERANCE_TICKS * tick - 1e-9) return;
        }
        working.forEach(this::cancel);
        submit(contract.instrumentId(), side, desired, "OPEN");
    }

    private void cancelWorkingQuotes() {
        try {
            for (Map<String, Object> order : orderGateway.openOrders()) cancel(order);
        } catch (Exception ex) {
            warnThrottled("cancel", "cannot list working quotes: " + ex.getMessage());
        }
    }

    private Map<String, List<Map<String, Object>>> openByInstrument() {
        Map<String, List<Map<String, Object>>> out = new HashMap<>();
        try {
            for (Map<String, Object> order : orderGateway.openOrders()) {
                out.computeIfAbsent(String.valueOf(order.get("instrument_id")),
                    ignored -> new ArrayList<>()).add(order);
        }
        } catch (Exception ex) {
            warnThrottled("open-orders", "cannot list working quotes: " + ex.getMessage());
        }
        return out;
    }

    private void cancel(Map<String, Object> order) {
        long id = (long) number(order.get("client_order_id"));
        if (id <= 0) return;
        try {
            orderGateway.cancel(id);
        } catch (Exception ex) {
            warnThrottled("cancel-" + id, "cancel failed for " + id + ": " + ex.getMessage());
        }
    }

    private void submit(String instrumentId, String side, double price, String offset) {
        try {
            long start = System.nanoTime();
            orderGateway.submit(new OrderIntent(config.strategyId(), instrumentId,
                "B".equals(side) ? Side.BUY : Side.SELL, price, carry.quoteQty(), false,
                TimeInForce.DAY, offset));
            metrics.recordOrder(start);
        } catch (Exception ex) {
            warnThrottled("submit-" + instrumentId + side, "quote rejected for " + instrumentId
                + " " + side + ": " + ex.getMessage());
        }
    }

    private void publishAlerts(Map<String, Object> current) {
        if (current.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Expiry expiry : expiriesOf(current)) {
            for (Contract contract : expiry.contracts()) {
                if (contract.opportunity() == null) continue;
                String key = contract.instrumentId() + ":" + contract.opportunity();
                Long previous = lastAlertAt.get(key);
                if (previous != null && now - previous < ALERT_INTERVAL_MS) continue;
                lastAlertAt.put(key, now);
                boolean buy = "BUY".equals(contract.opportunity());
                double price = buy ? contract.ask() : contract.bid();
                try {
                    client.alert(new OrderIntent(config.strategyId(), contract.instrumentId(),
                        buy ? Side.BUY : Side.SELL, price, carry.quoteQty(), false,
                        TimeInForce.IOC), "CARRY_" + contract.opportunity() + "_CANDIDATE "
                        + contract.code() + " " + (buy ? "ask=" + contract.ask()
                            + " <= buyCap=" + contract.buyCap()
                            : "bid=" + contract.bid() + " >= sellFloor=" + contract.sellFloor()));
                } catch (Exception ex) {
                    log.error("[carry] alert rejected", QuantLinkLog.event("fin.runner.system.carry_vol_runner"), ex);
                }
            }
        }
    }

    private void publishPnl() {
        if (pnlPublisher == null) return;
        try {
            Portfolio portfolio = new Portfolio(0);
            for (ControlPlaneClient.Position position : orderGateway.positions()) {
                portfolio.replacePosition(position.instrumentId(), position.netQty(),
                    position.avgPrice());
            }
            for (String instrumentId : watched) {
                ControlPlaneClient.Tick tick = latest.get(instrumentId);
                if (tick != null && tick.lastPrice() > 0) {
                    portfolio.mark(instrumentId, tick.lastPrice());
                }
            }
            pnlPublisher.publish(config.strategyId(), client.accountId(),
                orderGateway.counterpartyId(), deployment.deploymentId(),
                deployment.generation(), config.getLong("orderEpoch", 0), portfolio,
                orderGateway::exchangeFor);
        } catch (Exception ex) {
            warnThrottled("pnl", "PnL publish failed: " + ex.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Expiry> expiriesOf(Map<String, Object> state) {
        Object value = state.get("expiries");
        return value instanceof List<?> list ? (List<Expiry>) list : List.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object row : list) {
            if (row instanceof Map<?, ?> map) out.add((Map<String, Object>) map);
        }
        return out;
    }

    static double floorTick(double price, double tick) {
        return round(Math.max(tick, Math.floor(price / tick + 1e-9) * tick));
    }

    static double ceilTick(double price, double tick) {
        return round(Math.max(tick, Math.ceil(price / tick - 1e-9) * tick));
    }

    private static double round(double value) {
        return Math.round(value * 1e6) / 1e6;
    }

    private void warnThrottled(String key, String message) {
        long now = System.currentTimeMillis();
        Long previous = lastWarnAt.get(key);
        if (previous != null && now - previous < 30_000) return;
        lastWarnAt.put(key, now);
        log.warn("[carry] {}", message, QuantLinkLog.event("fin.runner.system.carry_vol_runner"));
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
