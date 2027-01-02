package com.quantlink.fin.runner;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.OrderLog;
import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.FatalExecutionException;
import com.quantlink.fin.aeron.OrderUpdateEnvelope;
import com.quantlink.fin.aeron.TradeEnvelope;
import com.quantlink.fin.aeron.VenueExecutionCodec;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.sbe.CancelRequestEncoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestV2Encoder;
import com.quantlink.fin.sbe.OrderType;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import com.quantlink.fin.sbe.TradeV2Decoder;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import net.logstash.logback.argument.StructuredArgument;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Direct Aeron order path.
 *
 * <p>The strategy thread never calls the control plane to place or cancel an
 * order. It publishes an SBE OrderRequest and maintains a local book from the
 * order-update/trade streams. A small, periodically refreshed risk snapshot is
 * required before opening risk; when it is stale the gateway fails closed for
 * risk-increasing orders while still allowing reducing orders.
 */
public final class AeronOrderGateway implements OrderGateway {
    private static final Logger log = LoggerFactory.getLogger(AeronOrderGateway.class);

    private record LocalOrder(long id, String instrumentId, String side, String offset,
                              double price, int qty, int filledQty, String status,
                              String requestId, long createdAtMillis) {
    }

    private record LocalPosition(int netQty, double avgPrice) {
    }

    /** Venue-scoped execution callback exposed to the unified access layer. */
    public interface ExecutionListener {
        void onOrderUpdate(OrderUpdateEnvelope update);

        void onTrade(TradeEnvelope trade);
    }

    private record InstrumentRule(double tickSize, int lotSize, boolean active,
                                  boolean option, int expiry, String exchange) {
    }

    private record SessionWindow(LocalTime start, LocalTime end) {
    }

    private final RunnerConfig config;
    private final ControlPlaneClient client;
    private final String strategyId;
    private final String accountId;
    private final String agentId;
    private final String routeId;
    private final String counterpartyId;
    private final String bookId;
    private final long fencingToken;
    private final long deploymentId;
    private final long orderEpoch;
    private final String environment;
    private volatile long deploymentGeneration;
    private final long riskMaxAgeMillis;
    private final long riskRefreshMillis;

    private final Aeron aeron;
    private final Publication orderPublication;
    private final Publication cancelPublication;
    private final Subscription updateSubscription;
    private final Subscription tradeSubscription;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final Map<Long, LocalOrder> orders = new ConcurrentHashMap<>();
    private final Map<String, LocalPosition> positions = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<ExecutionListener> executionListeners =
        new CopyOnWriteArrayList<>();
    private volatile Consumer<Throwable> fatalHandler = error -> {
    };
    private final Map<String, InstrumentRule> instruments = new ConcurrentHashMap<>();
    private final Map<String, List<SessionWindow>> sessions = new ConcurrentHashMap<>();
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /**
     * P1-11: bounded LRU. The DB trade insert is the durable dedup; this set
     * only absorbs Aeron redelivery, so it must not grow without limit.
     */
    private static final int TRADE_DEDUP_MAX = 100_000;
    private final Set<String> seenTrades = java.util.Collections.newSetFromMap(
        new java.util.LinkedHashMap<>(1024, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > TRADE_DEDUP_MAX;
            }
        });
    private volatile boolean tradeDedupDirty;
    private final Path tradeDedupFile;
    private final Path cacheDir;
    private final Path contextCache;
    private final Path instrumentsCache;
    private final Path sessionsCache;
    private final Path riskCache;
    private final Path idBlockCache;
    private final ObjectMapper cacheJson = new ObjectMapper();
    private long idBlockBase;
    private long idBlockSize;
    private long idBlockNext;
    private final Thread pollThread;
    private final Thread riskThread;
    private volatile boolean running = true;

    private volatile boolean riskLoaded;
    private volatile long lastRiskReportMs;
    private volatile long lastRiskRefreshMs;
    private volatile Map<String, Object> risk = Map.of();
    /** The runner's own latest prices for the price cage; null takes the risk snapshot's market. */
    private volatile ReferencePrices referencePrices;
    /** Refreshed by the risk thread; submit() only reads it, never calls HTTP. */
    private final IndicatorGateCache indicatorGate = new IndicatorGateCache();
    private volatile long tradedQtyAtSnapshot;
    private volatile long tradedQtySinceSnapshot;
    private volatile long lastOpeningOrderAtMillis;
    private final java.util.concurrent.atomic.AtomicLong backpressure = new java.util.concurrent.atomic.AtomicLong();
    private volatile long controlPlaneLagMs;
    private volatile long orderPublicationDisconnectedSince;

    /** A contract's latest price as the runner itself receives it; 0 when it has none yet. */
    @FunctionalInterface
    public interface ReferencePrices {
        double of(String instrumentId);
    }

    /**
     * Prices the price cage against the runner's own quotes, for a runner that receives them
     * itself (vol_reversion logs in to the quote service): the control plane may carry no
     * market data at all on such a host.
     */
    public void useReferencePrices(ReferencePrices prices) {
        this.referencePrices = prices;
    }

    public AeronOrderGateway(RunnerConfig config, ControlPlaneClient client) {
        this.config = config;
        this.client = client;
        this.strategyId = config.strategyId();
        this.cacheDir = Path.of(config.get("cacheDir",
            DeployEnvironment.current().dataRoot().resolve("runner-cache")
                .resolve(strategyId.replaceAll("[^A-Za-z0-9_.-]", "_")).toString()));
        this.contextCache = cacheDir.resolve("execution-context.json");
        this.instrumentsCache = cacheDir.resolve("instruments.json");
        this.sessionsCache = cacheDir.resolve("sessions.json");
        this.riskCache = cacheDir.resolve("risk.json");
        this.idBlockCache = cacheDir.resolve("client-order-block.json");
        Map<String, Object> context;
        try {
            context = client.executionContext();
            writeCache(contextCache, context);
        } catch (Exception ex) {
            context = readMap(contextCache);
            if (context.isEmpty()) {
                throw new IllegalStateException("execution context unavailable and no cache: "
                    + ex.getMessage(), ex);
            }
            log.warn("[order] execution context cache used; starting in close/cancel-only mode", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
        String configuredAccount = config.get("accountId", "");
        this.accountId = configuredAccount.isBlank()
            ? string(context.get("account_id")) : configuredAccount;
        if (accountId.isBlank()) {
            throw new IllegalStateException("accountId is required for Aeron orders");
        }
        int orderStream = config.getInt("orderStream", integer(context.get("order_stream"), 0));
        int cancelStream = config.getInt("cancelStream", integer(context.get("cancel_stream"), 0));
        int updateStream = config.getInt("updateStream", integer(context.get("update_stream"), 0));
        int tradeStream = config.getInt("tradeStream", integer(context.get("trade_stream"), 0));
        String orderChannel = firstNonBlank(string(context.get("order_channel")),
            config.orderChannel());
        String cancelChannel = firstNonBlank(string(context.get("cancel_channel")),
            config.cancelChannel());
        String updateChannel = firstNonBlank(string(context.get("update_channel")),
            config.updateChannel());
        String tradeChannel = firstNonBlank(string(context.get("trade_channel")),
            config.tradeChannel());
        if (orderStream <= 0 || cancelStream <= 0 || updateStream <= 0 || tradeStream <= 0) {
            throw new IllegalStateException("ORS execution streams are not configured for "
                + config.orsId());
        }
        this.agentId = firstNonBlank(config.get("agentId", ""),
            string(context.get("agent_id")), "legacy");
        this.routeId = firstNonBlank(config.get("routeId", ""), config.orsId(), "legacy");
        this.counterpartyId = firstNonBlank(config.get("counterpartyId", ""),
            string(context.get("venue_id")), "SIM");
        this.bookId = bookId(strategyId);
        this.fencingToken = config.getLong("fencingToken",
            longValue(context.get("fencing_token"), 0));
        this.deploymentId = config.getLong("deploymentId", 0);
        this.orderEpoch = config.getLong("orderEpoch", 0);
        this.deploymentGeneration = config.getLong("deploymentGeneration", 0);
        this.environment = config.get("environment",
            System.getenv().getOrDefault("QF_ENVIRONMENT", "SHADOW")).toUpperCase(java.util.Locale.ROOT);
        this.riskMaxAgeMillis = config.getLong("riskMaxAgeMillis", 15_000);
        this.riskRefreshMillis = config.getLong("riskRefreshMillis", 5_000);
        String dedup = config.get("tradeDedupFile",
            DeployEnvironment.current().dataRoot()
                .resolve("runner-" + strategyId.replaceAll("[^A-Za-z0-9_.-]", "_") + ".trades").toString());
        this.tradeDedupFile = Path.of(dedup);
        loadSeenTrades();
        loadClientOrderIdBlock();
        if (idBlockSize <= 0) {
            try {
                allocateClientOrderIdBlock();
            } catch (Exception ex) {
                log.warn("[order] client id block unavailable; cached block required for offline orders", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
            }
        }

        Aeron.Context aeronContext = new Aeron.Context();
        if (!config.aeronDir().isBlank()) {
            aeronContext.aeronDirectoryName(config.aeronDir());
        }
        aeron = Aeron.connect(aeronContext);
        orderPublication = aeron.addPublication(orderChannel, orderStream);
        cancelPublication = aeron.addPublication(cancelChannel, cancelStream);
        updateSubscription = aeron.addSubscription(updateChannel, updateStream);
        tradeSubscription = aeron.addSubscription(tradeChannel, tradeStream);

        loadInstruments();
        loadSessions();
        loadCachedRisk();
        seedOpenOrders();
        pollThread = new Thread(this::poll, "qf-order-events");
        pollThread.setDaemon(true);
        pollThread.start();
        riskThread = new Thread(this::refreshRisk, "qf-local-risk");
        riskThread.setDaemon(true);
        riskThread.start();
        long deadline = System.currentTimeMillis() + 5_000;
        while (!riskLoaded && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (!riskLoaded) {
            log.warn("[order] local risk snapshot unavailable; starting close/cancel-only", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
        log.info("[order] direct Aeron enabled account={} order={}:{} update={}:{} trade={}:{} agent={}", accountId, orderChannel, orderStream, updateChannel, updateStream, tradeChannel, tradeStream, agentId, QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
    }

    /**
     * Register a venue-scoped event listener. Callbacks run on the order I/O
     * thread; listeners must not block or call back into the gateway.
     */
    public AutoCloseable addExecutionListener(ExecutionListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener is required");
        executionListeners.add(listener);
        return () -> executionListeners.remove(listener);
    }

    /** Fatal execution loss must stop the runner; it must not be swallowed. */
    public void setFatalHandler(Consumer<Throwable> handler) {
        if (handler != null) fatalHandler = handler;
    }

    private void notifyOrderUpdate(OrderUpdateEnvelope update) {
        for (ExecutionListener listener : executionListeners) {
            try {
                listener.onOrderUpdate(update);
            } catch (FatalExecutionException ex) {
                fatalHandler.accept(ex);
                return;
            } catch (RuntimeException ex) {
                log.error("[order] execution listener failed on order update", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"), ex);
            }
        }
    }

    private void notifyTrade(TradeEnvelope trade) {
        for (ExecutionListener listener : executionListeners) {
            try {
                listener.onTrade(trade);
            } catch (FatalExecutionException ex) {
                fatalHandler.accept(ex);
                return;
            } catch (RuntimeException ex) {
                log.error("[order] execution listener failed on trade", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"), ex);
            }
        }
    }

    private StructuredArgument orderEvent(String event, LocalOrder order, Map<String, ?> extra) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("client_order_id", order.id());
        fields.put("request_id", order.requestId() == null ? "" : order.requestId());
        fields.put("account_id", accountId);
        fields.put("strategy_id", strategyId == null ? "" : strategyId);
        fields.put("instrument_id", order.instrumentId());
        fields.put("status", order.status());
        fields.put("side", order.side());
        fields.put("offset", order.offset());
        fields.put("price", order.price());
        fields.put("quantity", order.qty());
        fields.put("filled_quantity", order.filledQty());
        fields.put("remaining_quantity", Math.max(0, order.qty() - order.filledQty()));
        extra.forEach(fields::put);
        return OrderLog.event(event, fields);
    }

    @Override
    public synchronized Long submit(OrderIntent intent) throws Exception {
        if (!orderPublication.isConnected()) {
            throw new IllegalStateException("order publication is disconnected; rejecting order");
        }
        ensureRisk(intent);
        if ("OPEN".equalsIgnoreCase(intent.offset())) {
            indicatorGate.requireOpenAllowed(System.currentTimeMillis(), riskMaxAgeMillis);
        }
        for (LocalOrder existing : orders.values()) {
            if (!isTerminal(existing.status())
                && !"CANCEL_REQUESTED".equals(existing.status())
                && existing.instrumentId().equals(intent.instrumentId())
                && existing.side().equals(intent.side() == Side.BUY ? "B" : "S")
                && existing.offset().equals(intent.offset())
                && Math.abs(existing.price() - intent.price()) < 1e-9) {
                return existing.id();
            }
        }
        ensureNoSelfTrade(intent);
        long clientOrderId = nextClientOrderId();
        String requestId = UUID.randomUUID().toString();
        OrderRequestV2Encoder encoder = new OrderRequestV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(clientOrderId)
            .instrumentId(intent.instrumentId())
            .side(intent.side() == Side.BUY ? com.quantlink.fin.sbe.Side.BUY
                : com.quantlink.fin.sbe.Side.SELL)
            .offsetFlag(offset(intent.offset()))
            .orderType(intent.market() ? OrderType.MARKET : OrderType.LIMIT)
            .timeInForce(tif(intent.timeInForce()))
            .price(intent.price())
            .qty(intent.qty())
            .accountId(accountId)
            .strategyId(0)
            .timestamp(System.nanoTime())
            .targetAgentId(agentId)
            .routeId(routeId)
            .fencingToken(fencingToken)
            .requestId(requestId)
            .strategyKey(strategyId)
            .bookId(bookId)
            .counterpartyId(counterpartyId)
            .exchange(exchange(intent.instrumentId()))
            .deploymentId(deploymentId)
            .deploymentGeneration(deploymentGeneration)
            .orderEpoch(orderEpoch)
            .environment(environment);
        long result = orderPublication.offer(buffer, 0,
            encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH);
        if (result < 0) {
            backpressure.incrementAndGet();
            throw new IllegalStateException("Aeron order backpressure/not connected: " + result);
        }
        if ("OPEN".equalsIgnoreCase(intent.offset())) {
            lastOpeningOrderAtMillis = System.currentTimeMillis();
        }
        LocalOrder created = new LocalOrder(clientOrderId, intent.instrumentId(),
            intent.side() == Side.BUY ? "B" : "S", intent.offset(), intent.price(),
            intent.qty(), 0, "NEW", requestId, System.currentTimeMillis());
        orders.put(clientOrderId, created);
        if (log.isDebugEnabled()) {
            log.debug("order submitted", orderEvent("fin.runner.order.submitted", created, Map.of()));
        }
        return clientOrderId;
    }

    @Override
    public synchronized boolean cancel(long clientOrderId) {
        LocalOrder order = orders.get(clientOrderId);
        if (order == null) {
            return false;
        }
        CancelRequestEncoder encoder = new CancelRequestEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(clientOrderId)
            .instrumentId(order.instrumentId())
            .accountId(accountId)
            .timestamp(System.nanoTime())
            .requestId(UUID.randomUUID().toString());
        long result = cancelPublication.offer(buffer, 0,
            encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH);
        if (result < 0) {
            log.error("[order] cancel publish failed id={} result={}", clientOrderId, result, QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
            return false;
        }
        orders.computeIfPresent(clientOrderId, (id, current) -> {
            LocalOrder requested = new LocalOrder(current.id(), current.instrumentId(), current.side(),
                current.offset(), current.price(), current.qty(), current.filledQty(),
                "CANCEL_REQUESTED", current.requestId(), current.createdAtMillis());
            if (log.isDebugEnabled()) {
                log.debug("order cancel requested",
                    orderEvent("fin.runner.order.cancel_requested", requested, Map.of()));
            }
            return requested;
        });
        return true;
    }

    /** Hot-path metric: count without building the open-order list. */
    @Override
    public int queueDepth() {
        int count = 0;
        for (LocalOrder order : orders.values()) {
            if (isTerminal(order.status()) || "CANCEL_REQUESTED".equals(order.status())) {
                continue;
            }
            count++;
        }
        return count;
    }

    @Override
    public List<Map<String, Object>> openOrders() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocalOrder order : orders.values()) {
            if (isTerminal(order.status()) || "CANCEL_REQUESTED".equals(order.status())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("client_order_id", order.id());
            row.put("instrument_id", order.instrumentId());
            row.put("side", order.side());
            row.put("offset_flag", order.offset());
            row.put("price", order.price());
            row.put("qty", order.qty());
            row.put("filled_qty", order.filledQty());
            row.put("status", order.status());
            out.add(row);
        }
        return out;
    }

    @Override
    public List<ControlPlaneClient.Position> positions() {
        List<ControlPlaneClient.Position> out = new ArrayList<>();
        positions.forEach((instrument, position) ->
            out.add(new ControlPlaneClient.Position(instrument, position.netQty(),
                position.avgPrice())));
        return out;
    }

    @Override
    public long backpressureCount() {
        return backpressure.get();
    }

    @Override
    public long controlPlaneLagMs() {
        return controlPlaneLagMs;
    }

    @Override
    public double alignPrice(String instrumentId, Side side, double price) {
        InstrumentRule rule = instruments.get(instrumentId);
        if (rule == null || rule.tickSize() <= 0) return price;
        double steps = price / rule.tickSize();
        double aligned = side == Side.BUY
            ? Math.ceil(steps - 1e-9) : Math.floor(steps + 1e-9);
        return Math.max(rule.tickSize(), aligned * rule.tickSize());
    }

    /**
     * True once the Aeron client is closed for good: the media driver stopped, or timed the
     * client out after a long pause of this process. Nothing is sent or received after that.
     */
    public boolean aeronClosed() {
        return aeron.isClosed();
    }

    @Override
    public boolean ready() {
        return riskLoaded && System.currentTimeMillis() - lastRiskRefreshMs <= riskMaxAgeMillis;
    }

    private void ensureRisk(OrderIntent intent) {
        InstrumentRule rule = instruments.get(intent.instrumentId());
        if (rule == null || !rule.active()) {
            throw new IllegalStateException("inactive or unknown instrument for local risk: "
                + intent.instrumentId());
        }
        if (rule.lotSize() > 0 && intent.qty() % rule.lotSize() != 0) {
            throw new IllegalStateException("qty is not a multiple of lot size " + rule.lotSize());
        }
        if (rule.tickSize() > 0 && !intent.market()) {
            double remainder = Math.abs(intent.price()
                - Math.round(intent.price() / rule.tickSize()) * rule.tickSize());
            if (remainder > rule.tickSize() / 100.0) {
                throw new IllegalStateException("price is not aligned to tick " + rule.tickSize());
            }
        }
        boolean opening = "OPEN".equalsIgnoreCase(intent.offset());
        boolean fresh = ready();
        if (opening && Boolean.FALSE.equals(risk.get("pnlKnown"))) {
            throw new IllegalStateException("agent PnL is not available yet; OPEN is fail-closed");
        }
        if (opening && !fresh) {
            throw new IllegalStateException("local risk snapshot is stale; loaded="
                + riskLoaded + " ageMs=" + (System.currentTimeMillis() - lastRiskRefreshMs)
                + " maxAgeMs=" + riskMaxAgeMillis);
        }
        Map<String, Object> limits = map(risk.get("limits"));
        int maxSize = integer(limits.get("max_size"), 0);
        if (maxSize > 0 && intent.qty() > maxSize) {
            throw new IllegalStateException("order qty exceeds MAX_SIZE: " + intent.qty());
        }
        if (!opening) {
            return;
        }
        long minInterval = config.getLong("minOpenOrderIntervalMillis", 0);
        if (minInterval > 0
            && System.currentTimeMillis() - lastOpeningOrderAtMillis < minInterval) {
            throw new IllegalStateException("opening order rate limit: " + minInterval + "ms");
        }
        if (Boolean.TRUE.equals(risk.get("reduceOnly"))) {
            throw new IllegalStateException("system is in reduce-only mode");
        }
        if (Boolean.FALSE.equals(risk.get("venueAvailable"))) {
            throw new IllegalStateException("venue is unavailable or stale for account "
                + risk.get("accountId"));
        }
        boolean calendarRequired = !Boolean.FALSE.equals(risk.get("calendarRequired"));
        if (calendarRequired && (Boolean.FALSE.equals(risk.get("calendarAvailable"))
            || Boolean.FALSE.equals(risk.get("tradingDay")))) {
            throw new IllegalStateException("not a trading day or trading calendar unavailable");
        }
        if (Boolean.TRUE.equals(risk.get("reconciliationGateEnabled"))
            && !Boolean.TRUE.equals(risk.get("reconciliationPass"))) {
            throw new IllegalStateException(reconciliationReason());
        }
        double available = number(risk.get("available"), -1);
        if (available < 0) {
            throw new IllegalStateException("account available funds unavailable");
        }
        if (available <= 0) {
            throw new IllegalStateException("account has no available funds");
        }
        if (calendarRequired && !sessionOpen(intent.instrumentId(), limits)) {
            throw new IllegalStateException("outside trading session or closeout window: "
                + intent.instrumentId());
        }
        if (opening && rule.option() && rule.expiry() > 0) {
            java.time.YearMonth expiryMonth =
                com.quantlink.fin.runtime.option.OptionPricing.expiryMonth(rule.expiry());
            java.time.LocalDate expiry = expiryMonth.atEndOfMonth();
            if (!LocalDate.now(ZONE).isBefore(expiry.minusDays(3))) {
                throw new IllegalStateException("option near/after expiry: only CLOSE allowed: "
                    + intent.instrumentId());
            }
        }
        double maxDeviation = config.getDouble("maxPriceDeviationPct", 0);
        if (maxDeviation > 0) {
            ReferencePrices own = referencePrices;
            double reference = own != null
                ? own.of(intent.instrumentId())
                : number(map(map(risk.get("market")).get(intent.instrumentId())).get("lastPrice"), 0);
            if (reference <= 0) {
                throw new IllegalStateException("no reference price for price cage: "
                    + intent.instrumentId());
            }
            double deviation = Math.abs(intent.price() / reference - 1);
            if (deviation > maxDeviation) {
                throw new IllegalStateException("price cage rejected: deviation="
                    + String.format(java.util.Locale.ROOT, "%.4f", deviation)
                    + " max=" + maxDeviation);
            }
        }
        Map<String, Object> accountLimits = map(risk.get("accountLimits"));
        if (accountLimits.isEmpty() && config.getBoolean("requireAccountLimits", true)) {
            throw new IllegalStateException("account risk limits are not configured");
        }
        if (!accountLimits.isEmpty()) {
            int accountMaxOpen = integer(accountLimits.get("max_open_orders"), 0);
            if (accountMaxOpen > 0
                && integer(risk.get("accountOpenOrders"), 0) >= accountMaxOpen) {
                throw new IllegalStateException("account max open orders reached: " + accountMaxOpen);
            }
            int accountMaxTraded = integer(accountLimits.get("max_traded_qty"), 0);
            if (accountMaxTraded > 0
                && longValue(risk.get("accountTradedQty"), 0) + intent.qty() > accountMaxTraded) {
                throw new IllegalStateException("account max traded qty reached: " + accountMaxTraded);
            }
            int accountMaxGross = integer(accountLimits.get("max_gross_position"), 0);
            if (accountMaxGross > 0
                && integer(risk.get("accountGrossPosition"), 0) + intent.qty() > accountMaxGross) {
                throw new IllegalStateException("account max gross position reached: " + accountMaxGross);
            }
        }
        int maxOpen = integer(limits.get("max_open_orders"), 20);
        int maxOrders = integer(limits.get("max_orders"), 0);
        int openCap = maxOpen;
        if (maxOrders > 0 && (openCap <= 0 || maxOrders < openCap)) {
            openCap = maxOrders;
        }
        if (openCap > 0 && openOrderCount() >= openCap) {
            throw new IllegalStateException("strategy max open orders reached: " + openCap);
        }
        int maxPosition = integer(risk.get("maxPosition"),
            integer(limits.get("max_position"), 0));
        if (maxPosition > 0) {
            int current = positions.getOrDefault(intent.instrumentId(), new LocalPosition(0, 0))
                .netQty();
            int signed = intent.side() == Side.BUY ? intent.qty() : -intent.qty();
            if (Math.abs(current + signed) > maxPosition) {
                throw new IllegalStateException("strategy max position reached: "
                    + (current + signed) + " > " + maxPosition);
            }
        }
        int maxTraded = integer(limits.get("max_traded_qty"), 0);
        if (maxTraded > 0
            && tradedQtyAtSnapshot + tradedQtySinceSnapshot + intent.qty() > maxTraded) {
            throw new IllegalStateException("strategy max traded qty reached: " + maxTraded);
        }
        double lossLimit = Math.max(Math.max(
            number(limits.get("max_loss"), 0),
            number(limits.get("stop_loss"), 0)),
            number(limits.get("upnl_loss"), 0));
        if (lossLimit > 0 && number(risk.get("pnl"), 0) <= -lossLimit) {
            throw new IllegalStateException("strategy loss limit reached: "
                + number(risk.get("pnl"), 0));
        }
    }

    /**
     * Reject an order that would cross an existing local order on the opposite
     * side. SimLocal/CTP may match self-trades differently; the local gateway
     * must prevent them before publishing.
     */
    private void ensureNoSelfTrade(OrderIntent intent) {
        String side = intent.side() == Side.BUY ? "B" : "S";
        for (LocalOrder order : orders.values()) {
            if (isTerminal(order.status()) || "CANCEL_REQUESTED".equals(order.status())
                || !order.instrumentId().equals(intent.instrumentId())) {
                continue;
            }
            boolean opposite = !order.side().equals(side);
            if (!opposite) continue;
            boolean crosses = intent.side() == Side.BUY
                ? order.price() <= intent.price()
                : order.price() >= intent.price();
            if (crosses) {
                throw new IllegalStateException("self-trade prevention: "
                    + intent.instrumentId() + " crosses local order " + order.id());
            }
        }
    }

    private String reconciliationReason() {
        StringBuilder out = new StringBuilder("reconciliation gate is not passed: scope=STRATEGY:");
        out.append(strategyId);
        Object issues = risk.get("localReconciliationIssues");
        if (issues instanceof java.util.List<?> list && !list.isEmpty()) {
            out.append(" issues=[");
            for (int i = 0; i < list.size() && i < 3; i++) {
                if (i > 0) out.append("; ");
                out.append(String.valueOf(list.get(i)));
            }
            out.append(']');
        }
        Object last = risk.get("localReconciliationLastSuccess");
        if (last != null) out.append(" lastSuccess=").append(last);
        return out.toString();
    }

    private int openOrderCount() {
        int count = 0;
        for (LocalOrder order : orders.values()) {
            if (!isTerminal(order.status()) && !"CANCEL_REQUESTED".equals(order.status())) {
                count++;
            }
        }
        return count;
    }

    private void loadInstruments() {
        List<Map<String, Object>> rows;
        try {
            rows = client.instruments();
            writeCache(instrumentsCache, rows);
        } catch (Exception ex) {
            rows = readList(instrumentsCache);
            if (rows.isEmpty()) {
                throw new IllegalStateException("instrument metadata unavailable and no cache: "
                    + ex.getMessage(), ex);
            }
            log.warn("[order] instrument cache used: {}", instrumentsCache, QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
        for (Map<String, Object> row : rows) {
            String id = string(row.get("id"));
            if (id.isBlank()) continue;
            instruments.put(id, new InstrumentRule(
                number(row.get("tick_size"), 0),
                integer(row.get("lot_size"), 0),
                !Boolean.FALSE.equals(row.get("active")),
                "OPTION".equals(String.valueOf(row.get("instrument_type"))),
                integer(row.get("expiry"), 0), string(row.get("exchange"))));
        }
        if (instruments.isEmpty()) {
            throw new IllegalStateException("instrument metadata is empty");
        }
    }

    private void loadSessions() {
        List<Map<String, Object>> rows;
        try {
            rows = client.instrumentSessions();
            writeCache(sessionsCache, rows);
        } catch (Exception ex) {
            rows = readList(sessionsCache);
            log.warn("[order] session cache used: {}", sessionsCache, QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
        for (Map<String, Object> row : rows) {
            String instrument = string(row.get("instrument_id"));
            LocalTime start = parseTime(row.get("start_time"));
            LocalTime end = parseTime(row.get("end_time"));
            if (instrument.isBlank() || start == null || end == null) continue;
            sessions.computeIfAbsent(instrument, ignored -> new ArrayList<>())
                .add(new SessionWindow(start, end));
        }
    }

    @Override
    public boolean nearSessionEnd(String instrument, int minutesBefore, long nowMillis) {
        List<SessionWindow> windows = sessions.get(instrument);
        if (windows == null || windows.isEmpty() || minutesBefore <= 0) return false;
        LocalDateTime now = LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(nowMillis), ZONE);
        LocalTime nowTime = now.toLocalTime();
        for (SessionWindow window : windows) {
            boolean overnight = !window.end().isAfter(window.start());
            boolean active = overnight
                ? (!nowTime.isBefore(window.start()) || !nowTime.isAfter(window.end()))
                : (!nowTime.isBefore(window.start()) && !nowTime.isAfter(window.end()));
            if (!active) continue;
            LocalDate sessionDate = overnight && !nowTime.isAfter(window.end())
                ? now.toLocalDate().minusDays(1) : now.toLocalDate();
            LocalDateTime sessionEnd = LocalDateTime.of(
                sessionDate.plusDays(overnight ? 1 : 0), window.end());
            if (!now.isBefore(sessionEnd.minusMinutes(minutesBefore))) return true;
        }
        return false;
    }

    private boolean sessionOpen(String instrument, Map<String, Object> limits) {
        List<SessionWindow> windows = sessions.get(instrument);
        if (windows == null || windows.isEmpty()) {
            return true;
        }
        LocalTime nowTime = LocalTime.now(ZONE);
        LocalDateTime now = LocalDateTime.now(ZONE);
        if (inDayBreak(nowTime)) return false;
        int closeoutMinutes = integer(limits.get("closeout_before_end_minutes"), 3);
        for (SessionWindow window : windows) {
            boolean overnight = !window.end().isAfter(window.start());
            boolean active = overnight
                ? (!nowTime.isBefore(window.start()) || !nowTime.isAfter(window.end()))
                : (!nowTime.isBefore(window.start()) && !nowTime.isAfter(window.end()));
            if (!active) continue;
            LocalDate sessionDate = overnight && !nowTime.isAfter(window.end())
                ? LocalDate.now(ZONE).minusDays(1) : LocalDate.now(ZONE);
            LocalDateTime sessionEnd = LocalDateTime.of(
                sessionDate.plusDays(overnight ? 1 : 0), window.end());
            if (now.isBefore(sessionEnd.minusMinutes(closeoutMinutes))) {
                return true;
            }
        }
        return false;
    }

    private static boolean inDayBreak(LocalTime time) {
        return (!time.isBefore(LocalTime.of(10, 15)) && time.isBefore(LocalTime.of(10, 30)))
            || (!time.isBefore(LocalTime.of(11, 30)) && time.isBefore(LocalTime.of(13, 30)));
    }

    private static LocalTime parseTime(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        try {
            return LocalTime.parse(String.valueOf(value).substring(0, 5));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void seedOpenOrders() {
        try {
            for (Map<String, Object> row : client.openOrders(strategyId)) {
                long id = longValue(row.get("client_order_id"), 0);
                if (id == 0) continue;
                orders.put(id, new LocalOrder(id, string(row.get("instrument_id")),
                    string(row.get("side")), string(row.get("offset_flag")),
                    number(row.get("price"), 0), integer(row.get("qty"), 0),
                    integer(row.get("filled_qty"), 0), string(row.get("status")), "",
                    System.currentTimeMillis()));
            }
        } catch (Exception ex) {
            log.error("[order] open-order seed failed", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"), ex);
        }
    }

    private void poll() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                monitorOrderPublication();
                updateSubscription.poll(this::onOrderUpdate, 20);
                tradeSubscription.poll(this::onTrade, 20);
                Thread.sleep(1);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException ex) {
                log.error("[order] event poll failed", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"), ex);
            }
        }
    }

    /**
     * A disconnected order publication means the venue cannot receive new
     * orders. Open orders may still exist at the venue, so after reconnect we
     * cancel every local working order before allowing new risk.
     */
    private void monitorOrderPublication() {
        if (!orderPublication.isConnected()) {
            if (orderPublicationDisconnectedSince == 0) {
                orderPublicationDisconnectedSince = System.currentTimeMillis();
                log.error("[order] order publication disconnected; blocking OPEN", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
            }
            return;
        }
        if (orderPublicationDisconnectedSince > 0) {
            long outageMs = System.currentTimeMillis() - orderPublicationDisconnectedSince;
            orderPublicationDisconnectedSince = 0;
            log.error("[order] order publication reconnected after {}ms; cancelling local working orders", outageMs, QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
            for (LocalOrder order : new ArrayList<>(orders.values())) {
                if (!isTerminal(order.status()) && !"CANCEL_REQUESTED".equals(order.status())) {
                    cancel(order.id());
                }
            }
        }
    }

    private void onOrderUpdate(org.agrona.DirectBuffer data, int offset, int length,
                               io.aeron.logbuffer.Header header) {
        OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder()
            .wrapAndApplyHeader(data, offset, new MessageHeaderDecoder());
        try {
            notifyOrderUpdate(VenueExecutionCodec.toOrderUpdateEnvelope(decoder));
        } catch (RuntimeException ex) {
            log.warn("[order] invalid venue order-update envelope: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
        long id = decoder.clientOrderId();
        LocalOrder current = orders.get(id);
        if (current == null) {
            return;
        }
        String status = decoder.status().name();
        String reason = decoder.reason();
        if ("NEW".equals(status) && "ACCEPTED".equals(reason)) {
            status = "OPEN";
        }
        if (reason != null && reason.startsWith("CANCEL_FAILED:")) {
            status = "OPEN";
        }
        int filled = Math.max(current.filledQty(), decoder.filledQty());
        LocalOrder updated = new LocalOrder(current.id(), current.instrumentId(),
            current.side(), current.offset(), current.price(), current.qty(), filled,
            status, firstNonBlank(decoder.requestId(), current.requestId(), ""),
            current.createdAtMillis());
        if (isTerminal(status)) {
            orders.remove(id);
        } else {
            orders.put(id, updated);
        }
        if (log.isDebugEnabled()) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("order_id", decoder.exchangeOrderId() == null ? "" : decoder.exchangeOrderId());
            extra.put("reason", reason == null ? "" : reason);
            log.debug("order update received", orderEvent("fin.runner.order.updated", updated, extra));
        }
    }

    private void onTrade(org.agrona.DirectBuffer data, int offset, int length,
                         io.aeron.logbuffer.Header header) {
        TradeV2Decoder trade = new TradeV2Decoder()
            .wrapAndApplyHeader(data, offset, new MessageHeaderDecoder());
        String tradeId = trade.tradeId();
        String dedupKey = tradeDedupKey(trade, tradeId);
        if (tradeId != null && !tradeId.isBlank() && !seenTrades.add(dedupKey)) {
            return;
        }
        rememberTrade(dedupKey);
        try {
            notifyTrade(VenueExecutionCodec.toTradeEnvelope(trade));
        } catch (RuntimeException ex) {
            log.warn("[order] invalid venue trade envelope: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
        LocalOrder order = orders.get(trade.clientOrderId());
        String strategyKey = trade.strategyKey() == null ? null : trade.strategyKey().trim();
        if (strategyKey != null && !strategyKey.isBlank()
            && !strategyId.equals(strategyKey)) {
            return;
        }
        if (order == null && (strategyKey == null || strategyKey.isBlank())) {
            // Legacy/manual trade with no attribution: do not let it mutate
            // the strategy-owned local position.
            return;
        }
        int qty = trade.qty();
        boolean buy = trade.side() == com.quantlink.fin.sbe.Side.BUY;
        applyPosition(trade.instrumentId(), buy, qty, trade.price());
        tradedQtySinceSnapshot += qty;
        if (order != null) {
            LocalOrder filled = new LocalOrder(order.id(), order.instrumentId(), order.side(),
                order.offset(), order.price(), order.qty(),
                Math.min(order.qty(), order.filledQty() + qty),
                order.status(), order.requestId(), order.createdAtMillis());
            orders.put(order.id(), filled);
            if (log.isDebugEnabled()) {
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("trade_id", tradeId == null ? "" : tradeId);
                extra.put("last_price", trade.price());
                extra.put("last_quantity", qty);
                log.debug("order trade received", orderEvent("fin.runner.order.filled", filled, extra));
            }
        }
    }

    /**
     * CTP TradeID is unique per trading day, not globally. Scope the dedup key
     * by venue and trading day so a new session cannot suppress a real fill.
     */
    private static String tradeDedupKey(TradeV2Decoder trade, String tradeId) {
        long millis = trade.timestamp() / 1_000_000L;
        String day = Instant.ofEpochMilli(millis).atZone(ZONE).toLocalDate().toString();
        return trade.counterpartyId() + "|" + day + "|" + tradeId;
    }

    private void applyPosition(String instrumentId, boolean buy, int qty, double price) {
        positions.compute(instrumentId, (key, current) -> {
            LocalPosition position = current == null ? new LocalPosition(0, 0) : current;
            int net = position.netQty();
            double avg = position.avgPrice();
            if (net == 0) {
                return new LocalPosition(buy ? qty : -qty, price);
            }
            boolean sameDirection = (net > 0) == buy;
            if (sameDirection) {
                int absolute = Math.abs(net);
                double nextAvg = (avg * absolute + price * qty) / (absolute + qty);
                return new LocalPosition(net + (buy ? qty : -qty), nextAvg);
            }
            int next = net + (buy ? qty : -qty);
            double nextAvg = next == 0 ? 0
                : Integer.signum(next) != Integer.signum(net) ? price : avg;
            return new LocalPosition(next, nextAvg);
        });
    }

    private void refreshRisk() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                indicatorGate.update(client.indicatorGate(strategyId), System.currentTimeMillis());
            } catch (Exception ex) {
                // Keep the last verdict; it ages out after riskMaxAgeMillis and opens fail closed.
                log.error("[risk] indicator gate refresh failed (fail-closed for opens once stale): {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
            }
            try {
                Map<String, Object> snapshot = client.riskSnapshot();
                applyRiskSnapshot(snapshot);
                try {
                    publishRiskReport(snapshot);
                } catch (Exception ex) {
                    log.warn("[risk] report skipped: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
                }
                try {
                    ControlPlaneClient.DeploymentState state = client.deploymentState();
                    if (state.generation() > 0) deploymentGeneration = state.generation();
                } catch (Exception ignored) {
                    // Keep the last known generation; the deployment lease is
                    // refreshed on the next cycle.
                }
                writeCache(riskCache, snapshot);
                reconcileOpenOrders();
                checkpointSeenTrades();
                lastRiskRefreshMs = System.currentTimeMillis();
                if (!riskLoaded) {
                    log.info("[risk] snapshot loaded: positions={} openOrders={} pnl={}", positions.size(), risk.get("openOrders"), risk.get("pnl"), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
                }
                riskLoaded = true;
            } catch (Exception ex) {
                log.error("[risk] snapshot refresh failed (fail-closed for opens): {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
            }
            try {
                Thread.sleep(riskRefreshMillis);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void publishRiskReport(Map<String, Object> snapshot) {
        long now = System.currentTimeMillis();
        if (now - lastRiskReportMs < 10_000) return;
        Map<String, Object> report = buildRiskReport(strategyId, accountId, snapshot, Instant.now());
        if (report.isEmpty()) return;
        client.riskReport(report);
        lastRiskReportMs = now;
    }

    /** Usage is computed by the runtime from its snapshot; the control plane only stores it. */
    static Map<String, Object> buildRiskReport(String strategyId, String accountId,
                                               Map<String, Object> snapshot, Instant now) {
        Map<String, Object> accountLimits = map(snapshot.get("accountLimits"));
        if (accountLimits.isEmpty()) return Map.of();
        double maxOpen = number(accountLimits.get("max_open_orders"), 0);
        double maxTraded = number(accountLimits.get("max_traded_qty"), 0);
        double maxGross = number(accountLimits.get("max_gross_position"), 0);
        double maxNotional = number(accountLimits.get("max_notional"), 0);
        double usedOpen = number(snapshot.get("accountOpenOrders"), 0);
        double usedTraded = number(snapshot.get("accountTradedQty"), 0);
        double usedGross = number(snapshot.get("accountGrossPosition"), 0);
        // The snapshot has no mark price, so notional usage is reported as 0
        // until the runtime has a trustworthy mark; the limit is still shown.
        double usedNotional = 0;

        double ratio = 0;
        boolean anyLimit = false;
        if (maxOpen > 0) { ratio = Math.max(ratio, usedOpen / maxOpen); anyLimit = true; }
        if (maxTraded > 0) { ratio = Math.max(ratio, usedTraded / maxTraded); anyLimit = true; }
        if (maxGross > 0) { ratio = Math.max(ratio, usedGross / maxGross); anyLimit = true; }
        if (maxNotional > 0) { ratio = Math.max(ratio, usedNotional / maxNotional); anyLimit = true; }
        if (!anyLimit) return Map.of();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("strategyId", strategyId);
        report.put("accountId", accountId);
        report.put("asOf", now.toString());
        report.put("limits", Map.of(
            "maxOpenOrders", maxOpen,
            "maxTradedQty", maxTraded,
            "maxGrossPosition", maxGross,
            "maxNotional", maxNotional));
        report.put("used", Map.of(
            "openOrders", usedOpen,
            "tradedQty", usedTraded,
            "grossPosition", usedGross,
            "notional", usedNotional));
        report.put("remaining", Map.of(
            "openOrders", Math.max(0, maxOpen - usedOpen),
            "tradedQty", Math.max(0, maxTraded - usedTraded),
            "grossPosition", Math.max(0, maxGross - usedGross),
            "notional", Math.max(0, maxNotional - usedNotional)));
        report.put("utilization", ratio);
        return report;
    }

    private void applyRiskSnapshot(Map<String, Object> snapshot) {
        risk = snapshot;
        tradedQtyAtSnapshot = longValue(snapshot.get("tradedQty"), 0);
        tradedQtySinceSnapshot = 0;
        long serverTime = longValue(snapshot.get("serverTime"), 0);
        if (serverTime > 0) {
            controlPlaneLagMs = Math.max(0, System.currentTimeMillis() - serverTime);
        }
        Object rows = snapshot.get("positions");
        if (rows instanceof List<?> list) {
            String leg1 = config.get("leg1", "");
            String leg2 = config.get("leg2", "");
            boolean pairStrategy = !leg1.isBlank() && !leg2.isBlank();
            Map<String, LocalPosition> next = new LinkedHashMap<>();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> row)) continue;
                String instrument = string(row.get("instrument_id"));
                if (instrument.isBlank()) continue;
                // A pair runner must never seed unrelated account positions:
                // they have no scoped mark and would make PnL permanently stale.
                if (pairStrategy && !instrument.equals(leg1) && !instrument.equals(leg2)) continue;
                int longQty = integer(row.get("long_qty"), 0);
                int shortQty = integer(row.get("short_qty"), 0);
                next.put(instrument, new LocalPosition(longQty - shortQty,
                    number(row.get("avg_price"), 0)));
            }
            // P0-04: the runner owns its position book, built from Aeron fills.
            // The management-plane snapshot is only a bootstrap source when the
            // local book is still empty; afterwards it may only report drift.
            if (positions.isEmpty()) {
                positions.putAll(next);
            } else {
                for (Map.Entry<String, LocalPosition> entry : next.entrySet()) {
                    LocalPosition local = positions.get(entry.getKey());
                    int localNet = local == null ? 0 : local.netQty();
                    if (localNet != entry.getValue().netQty()) {
                        log.warn("[risk] position drift instrument={} local={} snapshot={} (local book kept)", entry.getKey(), localNet, entry.getValue().netQty(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
                    }
                }
            }
        }
    }

    private void loadCachedRisk() {
        Map<String, Object> snapshot = readMap(riskCache);
        if (snapshot.isEmpty()) return;
        applyRiskSnapshot(snapshot);
        try {
            lastRiskRefreshMs = Files.getLastModifiedTime(riskCache).toMillis();
        } catch (Exception ignored) {
            lastRiskRefreshMs = 0;
        }
        riskLoaded = true;
        log.warn("[order] cached risk snapshot loaded; OPEN stays fail-closed until refresh", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
    }

    private void reconcileOpenOrders() {
        try {
            java.util.Set<Long> active = new java.util.HashSet<>();
            for (Map<String, Object> row : client.openOrders(strategyId)) {
                active.add(longValue(row.get("client_order_id"), 0));
            }
            long now = System.currentTimeMillis();
            // The control plane can lag or miss a snapshot. Never delete a
            // local working order merely because it is absent remotely: doing
            // so hides real pending exposure. Report drift only; terminal
            // state must come from the venue/order events.
            for (Map.Entry<Long, LocalOrder> entry : orders.entrySet()) {
                LocalOrder order = entry.getValue();
                if (!isTerminal(order.status())
                    && !"CANCEL_REQUESTED".equals(order.status())
                    && now - order.createdAtMillis() > 10_000
                    && !active.contains(order.id())) {
                    log.warn("[order] open-order drift clientOrderId={} status={} (local book kept)", order.id(), order.status(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
                }
            }
        } catch (Exception ex) {
            log.error("[order] open-order reconcile failed", QuantLinkLog.event("fin.runner.order.aeron_order_gateway"), ex);
        }
    }

    private void writeCache(Path path, Object value) {
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, cacheJson.writeValueAsString(value),
                java.nio.charset.StandardCharsets.UTF_8);
            Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ex) {
            log.warn("[order] cache write failed {}: {}", path, ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
    }

    private Map<String, Object> readMap(Path path) {
        if (!Files.isRegularFile(path)) return Map.of();
        try {
            return cacheJson.readValue(Files.readString(path), new TypeReference<>() { });
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private List<Map<String, Object>> readList(Path path) {
        if (!Files.isRegularFile(path)) return List.of();
        try {
            return cacheJson.readValue(Files.readString(path), new TypeReference<>() { });
        } catch (Exception ex) {
            return List.of();
        }
    }

    private synchronized long nextClientOrderId() {
        if (idBlockSize <= 0 || idBlockNext < idBlockBase
            || idBlockNext >= idBlockBase + idBlockSize) {
            allocateClientOrderIdBlock();
        }
        long id = idBlockNext++;
        // P1-11: persisting on every id was a file write per order. The block
        // is leased in millions, so a periodic checkpoint loses nothing that a
        // restart cannot recover by leasing a fresh block.
        if ((id & 0x3FF) == 0 || idBlockNext >= idBlockBase + idBlockSize - 100) {
            saveClientOrderIdBlock();
        }
        if (id > 999_999_999_999L) {
            throw new IllegalStateException("client order id space exhausted");
        }
        return id;
    }

    private void loadClientOrderIdBlock() {
        if (!Files.isRegularFile(idBlockCache)) return;
        try {
            Map<String, Object> row = readMap(idBlockCache);
            idBlockBase = longValue(row.get("base"), 0);
            idBlockSize = longValue(row.get("size"), 0);
            idBlockNext = longValue(row.get("next"), 0);
        } catch (Exception ex) {
            log.warn("[order] client id block cache load failed: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
    }

    private void saveClientOrderIdBlock() {
        if (idBlockSize <= 0) return;
        writeCache(idBlockCache, Map.of(
            "base", idBlockBase, "size", idBlockSize, "next", idBlockNext));
    }

    private synchronized void allocateClientOrderIdBlock() {
        try {
            ControlPlaneClient.ClientOrderIdBlock block =
                client.allocateClientOrderIds(1_000_000L);
            if (block.base() <= 0 || block.size() <= 0
                || block.base() + block.size() > 900_000_000_000L) {
                throw new IllegalStateException("invalid client order id block: " + block);
            }
            idBlockBase = block.base();
            idBlockSize = block.size();
            idBlockNext = block.base();
            saveClientOrderIdBlock();
        } catch (Exception ex) {
            throw new IllegalStateException("client order id allocator unavailable: "
                + ex.getMessage(), ex);
        }
    }

    @Override
    public void close() {
        running = false;
        checkpointSeenTrades();
        if (pollThread != null) pollThread.interrupt();
        if (riskThread != null) riskThread.interrupt();
        try {
            if (pollThread != null) pollThread.join(1000);
            if (riskThread != null) riskThread.join(1000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        updateSubscription.close();
        tradeSubscription.close();
        orderPublication.close();
        cancelPublication.close();
        aeron.close();
    }

    private void loadSeenTrades() {
        try {
            if (!Files.isRegularFile(tradeDedupFile)) return;
            Files.readAllLines(tradeDedupFile, StandardCharsets.UTF_8).stream()
                .map(String::trim).filter(line -> !line.isBlank()).forEach(seenTrades::add);
            log.info("[order] loaded {} trade ids from {}", seenTrades.size(), tradeDedupFile, QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        } catch (Exception ex) {
            log.error("[order] trade dedup load failed: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
    }

    private void rememberTrade(String tradeId) {
        if (tradeId == null || tradeId.isBlank()) return;
        tradeDedupDirty = true;
    }

    /** Checkpoint the dedup window; called from the 5s risk thread and on close. */
    private void checkpointSeenTrades() {
        if (!tradeDedupDirty) return;
        try {
            Files.createDirectories(tradeDedupFile.toAbsolutePath().getParent());
            Path tmp = tradeDedupFile.resolveSibling(
                tradeDedupFile.getFileName().toString() + ".tmp");
            Files.write(tmp, seenTrades, StandardCharsets.UTF_8);
            Files.move(tmp, tradeDedupFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            tradeDedupDirty = false;
        } catch (Exception ex) {
            log.error("[order] trade dedup checkpoint failed: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.order.aeron_order_gateway"));
        }
    }

    private static boolean isTerminal(String status) {
        return List.of("FILLED", "CANCELED", "REJECTED", "SEND_FAILED").contains(status);
    }

    private static Offset offset(String value) {
        if ("CLOSE".equalsIgnoreCase(value)) return Offset.CLOSE;
        if ("CLOSE_TODAY".equalsIgnoreCase(value)) return Offset.CLOSE_TODAY;
        if ("CLOSE_YESTERDAY".equalsIgnoreCase(value)) return Offset.CLOSE_YESTERDAY;
        return Offset.OPEN;
    }

    private static com.quantlink.fin.sbe.TimeInForce tif(TimeInForce tif) {
        return switch (tif) {
            case DAY -> com.quantlink.fin.sbe.TimeInForce.DAY;
            case FAK -> com.quantlink.fin.sbe.TimeInForce.FAK;
            case FOK -> com.quantlink.fin.sbe.TimeInForce.FOK;
            case IOC -> com.quantlink.fin.sbe.TimeInForce.IOC;
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw ? (Map<String, Object>) raw : Map.of();
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return "";
    }

    @Override
    public String counterpartyId() {
        return counterpartyId;
    }

    @Override
    public String exchangeFor(String instrumentId) {
        return exchange(instrumentId);
    }

    private String exchange(String instrumentId) {
        InstrumentRule rule = instruments.get(instrumentId);
        return rule == null || rule.exchange() == null ? "" : rule.exchange();
    }

    private static String bookId(String strategyId) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5")
                .digest(strategyId.getBytes(StandardCharsets.UTF_8));
            long msb = 0;
            long lsb = 0;
            for (int i = 0; i < 8; i++) msb = (msb << 8) | (digest[i] & 0xffL);
            for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (digest[i] & 0xffL);
            return new UUID(msb, lsb).toString();
        } catch (Exception ex) {
            throw new IllegalStateException("cannot derive book id for " + strategyId, ex);
        }
    }

    private static int integer(Object value, int fallback) {
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static long longValue(Object value, long fallback) {
        if (value instanceof Number number) return number.longValue();
        try {
            return value == null ? fallback : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static double number(Object value, double fallback) {
        if (value instanceof Number number) return number.doubleValue();
        try {
            return value == null ? fallback : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
