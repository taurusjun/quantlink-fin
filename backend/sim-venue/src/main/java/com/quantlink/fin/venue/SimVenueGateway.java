package com.quantlink.fin.venue;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AccountSnapshotPublisher;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.sbe.CancelRequestV2Decoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestV2Decoder;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.PositionSnapshotV2Encoder;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/** Formal Aeron/SBE boundary of a standalone simulated venue. */
public final class SimVenueGateway implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SimVenueGateway.class);

    public record Config(
        String venueId,
        String accountId,
        String agentId,
        long fencingToken,
        String orderChannel,
        int orderStream,
        String cancelChannel,
        int cancelStream,
        String updateChannel,
        int updateStream,
        String tradeChannel,
        int tradeStream,
        String mdChannel,
        int mdStream,
        int positionStream,
        int accountStream,
        int sessionStream,
        Path snapshotFile,
        Path journalFile,
        Path healthFile
    ) {
    }

    private final Config config;
    private final SimExchange exchange;
    private final VenueStore store;
    /** Null when quotes are handed in with {@link #offerMarketData} (the venue reads a quote service itself). */
    private final MarketDataSubscriber marketData;
    private final Queue<SimMarketData> offered = new ConcurrentLinkedQueue<>();
    private final Subscription orderRequests;
    private final Subscription cancelRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final Publication positionSnapshots;
    private final Publication sessionSnapshots;
    private final AccountSnapshotPublisher accountSnapshots;
    private long lastAccountSnapshotAt;
    private long lastPositionSnapshotAt;
    private long lastSessionSnapshotAt;
    private final long publicationEpoch = System.currentTimeMillis();
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[8192]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();
    private static final int RECENT_ORDER_LIMIT = 10_000;
    private static final long PUBLISH_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);
    private final Map<Long, SimOrderUpdate> recentUpdates = new LinkedHashMap<>();
    /** P0-05: deployment context captured from each order request. */
    private record DeployCtx(long deploymentId, long generation, long orderEpoch,
                             String routeId, String environment) {
        static final DeployCtx DEFAULT = new DeployCtx(0, 0, 0, "", "SHADOW");
    }
    private final Map<Long, DeployCtx> deployCtx = new java.util.concurrent.ConcurrentHashMap<>();
    private long sequence;
    private final java.util.concurrent.atomic.AtomicLong updateSequence;
    private volatile long lastEventAt = System.currentTimeMillis();
    private volatile long lastHealthAt;
    private long duplicateOrders;
    private long backpressureEvents;
    private long persistenceErrors;
    private volatile String lastPersistenceError = "";
    private long ordersReceived;
    private long ordersRejected;
    private long tradesFilled;
    private long marketDataTicks;
    private volatile long lastMatchLatencyNanos;
    private volatile long maxMatchLatencyNanos;
    private volatile long lastSnapshotAt;

    public SimVenueGateway(Aeron aeron, SimExchange exchange, VenueStore store, Config config) {
        this.config = config;
        this.exchange = exchange;
        this.store = store;
        this.sequence = store == null || store.latest() == null ? 0 : store.latest().sequence();
        this.updateSequence = new java.util.concurrent.atomic.AtomicLong(
            this.sequence * 1_000_000L);
        this.marketData = config.mdStream() > 0
            ? new MarketDataSubscriber(aeron, config.mdChannel(), config.mdStream()) : null;
        this.orderRequests = aeron.addSubscription(config.orderChannel(), config.orderStream());
        this.cancelRequests = aeron.addSubscription(config.cancelChannel(), config.cancelStream());
        this.orderUpdates = aeron.addPublication(config.updateChannel(), config.updateStream());
        this.trades = aeron.addPublication(config.tradeChannel(), config.tradeStream());
        this.positionSnapshots = aeron.addPublication(AeronStreams.CHANNEL,
            config.positionStream() > 0 ? config.positionStream() : AeronStreams.SIMVENUE_POSITION_SNAPSHOT);
        this.accountSnapshots = new AccountSnapshotPublisher(aeron, AeronStreams.CHANNEL,
            config.accountStream() > 0 ? config.accountStream()
                : AeronStreams.SIMVENUE_ACCOUNT_SNAPSHOT);
        this.sessionSnapshots = aeron.addPublication(AeronStreams.CHANNEL,
            config.sessionStream() > 0 ? config.sessionStream() : 4120);
        seedRecentOrders();
    }

    private void seedRecentOrders() {
        for (SimExchange.OpenOrder order : exchange.openOrders()) {
            SimOrderRequest request = order.request();
            recentUpdates.put(request.clientOrderId(), new SimOrderUpdate(
                request.clientOrderId(), request.instrumentId(), request.side(),
                order.filled() > 0 ? SimOrderStatus.PARTIAL : SimOrderStatus.OPEN,
                order.filled(), order.remaining(),
                order.filled() == 0 ? 0.0 : order.filledAmount() / order.filled(),
                "", request.requestId(), request.strategyKey()));
        }
    }

    public boolean isConnected() {
        return (marketData == null || marketData.isConnected()) && orderRequests.isConnected()
            && cancelRequests.isConnected() && orderUpdates.isConnected()
            && trades.isConnected();
    }

    public int poll(int fragmentLimit) {
        int work = marketData != null ? marketData.poll(this::onMarketData, fragmentLimit) : drainOffered(fragmentLimit);
        int[] orders = {0};
        orderRequests.poll((b, offset, length, header) -> {
            OrderRequestV2Decoder request = new OrderRequestV2Decoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            onOrder(request);
            orders[0]++;
        }, fragmentLimit);
        int[] cancels = {0};
        cancelRequests.poll((b, offset, length, header) -> {
            CancelRequestV2Decoder request = new CancelRequestV2Decoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            onCancel(request);
            cancels[0]++;
        }, fragmentLimit);
        writeHealth();
        publishAccountSnapshot();
        publishPositionSnapshot();
        publishSessionSnapshot();
        return work + orders[0] + cancels[0];
    }

    private void publishPositionSnapshot() {
        long now = System.currentTimeMillis();
        if (now - lastPositionSnapshotAt < 1000) return;
        lastPositionSnapshotAt = now;
        long nowNanos = now * 1_000_000L;
        String snapshotId = String.valueOf(nowNanos);
        for (SimExchange.SimPosition position : exchange.positionsSnapshot()) {
            int net = position.netQty();
            int longQty = Math.max(0, net);
            int shortQty = Math.max(0, -net);
            PositionSnapshotV2Encoder encoder = new PositionSnapshotV2Encoder()
                .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
                .accountId(config.accountId())
                .instrumentId(position.instrumentId())
                .longQty(longQty)
                .shortQty(shortQty)
                .todayLong(Math.max(0, position.todayLong()))
                .todayShort(Math.max(0, position.todayShort()))
                .yesterdayLong(Math.max(0, position.yesterdayLong()))
                .yesterdayShort(Math.max(0, position.yesterdayShort()))
                .avgPrice(position.avgPrice())
                .timestamp(nowNanos)
                .longAvgPrice(position.avgPrice())
                .shortAvgPrice(position.avgPrice())
                .exchange("SHFE")
                .counterpartyId(config.venueId())
                .deploymentId(0)
                .deploymentGeneration(0)
                .orderEpoch(0)
                .fencingToken(config.fencingToken())
                .settlementPrice(0)
                .environment("SHADOW")
                .snapshotId(snapshotId)
                .source(com.quantlink.fin.sbe.DataSource.SIM);
            long result = positionSnapshots.offer(buffer, 0, encoder.encodedLength());
            if (result < 0) {
                log.warn("[sim-venue] position snapshot offer failed: {}", result, QuantLinkLog.event("fin.venue.system.sim_venue_gateway"));
                return;
            }
        }
        PositionSnapshotV2Encoder end = new PositionSnapshotV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .accountId(config.accountId())
            .instrumentId("")
            .timestamp(nowNanos)
            .counterpartyId(config.venueId())
            .fencingToken(config.fencingToken())
            .environment("SHADOW")
            .snapshotId(snapshotId)
            .source(com.quantlink.fin.sbe.DataSource.SIM);
        positionSnapshots.offer(buffer, 0, end.encodedLength());
    }

    private void publishSessionSnapshot() {
        long now = System.currentTimeMillis();
        if (now - lastSessionSnapshotAt < 1000) return;
        lastSessionSnapshotAt = now;
        long nowNanos = now * 1_000_000L;
        com.quantlink.fin.sbe.VenueSessionEncoder encoder =
            new com.quantlink.fin.sbe.VenueSessionEncoder()
                .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
                .counterpartyId(config.venueId())
                .accountId(config.accountId())
                .orsId(config.agentId() == null || config.agentId().isBlank()
                    ? config.venueId() : config.agentId())
                .sourceSessionId(Math.max(1, config.fencingToken()))
                .sourcePublicationEpoch(publicationEpoch)
                .fencingToken(config.fencingToken())
                .tradingDay(java.time.LocalDate.now()
                    .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE))
                .loginState(com.quantlink.fin.sbe.GatewayState.UP)
                .settlementState(com.quantlink.fin.sbe.SettlementState.NONE)
                .leaseExpiry(0)
                .adapterSessionId("sim-venue-" + config.accountId())
                .state(com.quantlink.fin.sbe.VenueSessionState.READY)
                .reason("")
                .timestamp(nowNanos);
        var seqs = encoder.lastSeqByStreamCount(6);
        seqs.next().streamId(config.orderStream()).lastSeq(updateSequence.get() / 1_000_000L);
        seqs.next().streamId(config.updateStream()).lastSeq(updateSequence.get());
        seqs.next().streamId(config.tradeStream()).lastSeq(tradesFilled);
        seqs.next().streamId(config.positionStream()).lastSeq(0);
        seqs.next().streamId(config.accountStream()).lastSeq(0);
        seqs.next().streamId(config.sessionStream()).lastSeq(0);
        long result = sessionSnapshots.offer(buffer, 0, encoder.encodedLength());
        // a status broadcast: no reader is normal (nothing on pc117 reads it), not a failure
        if (result < 0 && result != Publication.NOT_CONNECTED) {
            log.warn("[sim-venue] session snapshot offer failed: {}", result, QuantLinkLog.event("fin.venue.system.sim_venue_gateway"));
        }
    }

    private void publishAccountSnapshot() {
        long now = System.currentTimeMillis();
        if (now - lastAccountSnapshotAt < 1000) return;
        lastAccountSnapshotAt = now;
        SimExchange.SimAccount account = exchange.account();
        double marketValue = 0;
        double positionProfit = 0;
        for (SimExchange.SimPosition position : exchange.positionsSnapshot()) {
            if (position.netQty() == 0) continue;
            double mark = exchange.markPrice(position.instrumentId());
            if (mark <= 0) mark = position.avgPrice();
            marketValue += position.netQty() * mark;
            positionProfit += position.netQty() * (mark - position.avgPrice());
        }
        double equity = account.cash() + marketValue;
        long nowNanos = System.currentTimeMillis() * 1_000_000L;
        accountSnapshots.publish(config.accountId(), equity, equity, 0, 0,
            account.fees(), account.realisedPnl(), positionProfit, 0, 0,
            nowNanos, config.venueId(), "SHADOW", String.valueOf(nowNanos),
            java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE),
            5000);
    }

    /**
     * A quote from a source outside Aeron (the quote service the venue logs in to). Any thread may
     * call it; the quote is applied on the polling thread, as a quote from the stream is.
     */
    public void offerMarketData(SimMarketData data) {
        offered.add(data);
    }

    private int drainOffered(int limit) {
        int work = 0;
        SimMarketData data;
        while (work < limit && (data = offered.poll()) != null) {
            applyMarketData(data);
            work++;
        }
        return work;
    }

    private void onMarketData(MarketDataMessage message) {
        applyMarketData(new SimMarketData(message.instrumentId(), message.bidPrices(), message.bidQtys(),
            message.askPrices(), message.askQtys()));
    }

    private void applyMarketData(SimMarketData data) {
        marketDataTicks++;
        long matchStart = System.nanoTime();
        List<SimExchange.SimResult> results = exchange.updateMarketData(data);
        for (SimExchange.SimResult result : results) {
            remember(result.update());
            DeployCtx ctx = ctx(result.update().clientOrderId());
            publishUpdate(result.update());
            for (SimFill fill : result.fills()) {
                publish(trades, buffer, SimOrderCodec.encodeTrade(fill, buffer, 0,
                    config.accountId(), config.venueId(), ctx.environment(), ctx.deploymentId(),
                    ctx.generation(), ctx.orderEpoch(), ctx.routeId()));
            }
        }
        if (!results.isEmpty()) {
            recordMatchLatency(matchStart);
            for (SimExchange.SimResult result : results) {
                tradesFilled += result.fills().size();
            }
            lastEventAt = System.currentTimeMillis();
            persist();
        }
    }

    private void onOrder(OrderRequestV2Decoder request) {
        String account = request.accountId();
        if (!allowed(account, request.targetAgentId(), request.fencingToken())) {
            reject(request, "ACCOUNT_AGENT_OR_FENCING_MISMATCH");
            return;
        }
        SimOrderUpdate duplicate = recentUpdates.get(request.clientOrderId());
        if (duplicate != null) {
            duplicateOrders++;
            publishUpdate(duplicate);
            return;
        }
        SimOrderRequest order;
        try {
            order = new SimOrderRequest(
                request.clientOrderId(), request.instrumentId(),
                request.side() == com.quantlink.fin.sbe.Side.BUY ? SimSide.BUY : SimSide.SELL,
                request.price(), request.qty(), request.orderType() == com.quantlink.fin.sbe.OrderType.MARKET,
                tif(request.timeInForce()), request.requestId(), request.strategyKey(),
                account, offset(request.offsetFlag()));
        } catch (IllegalArgumentException ex) {
            reject(request, "INVALID_ORDER: " + ex.getMessage());
            return;
        }
        ordersReceived++;
        deployCtx.put(request.clientOrderId(), new DeployCtx(request.deploymentId(),
            request.deploymentGeneration(), request.orderEpoch(), request.routeId(),
            request.environment()));
        long matchStart = System.nanoTime();
        SimExchange.SimResult result;
        try {
            result = exchange.submitOrder(order, System.currentTimeMillis() * 1_000_000L);
        } catch (IllegalArgumentException ex) {
            reject(request, "INVALID_ORDER: " + ex.getMessage());
            return;
        }
        recordMatchLatency(matchStart);
        if (result.update().status() == SimOrderStatus.REJECTED) ordersRejected++;
        tradesFilled += result.fills().size();
        DeployCtx ctx = ctx(result.update().clientOrderId());
        publishUpdate(result.update());
        for (SimFill fill : result.fills()) {
            publish(trades, buffer, SimOrderCodec.encodeTrade(fill, buffer, 0,
                config.accountId(), config.venueId(), ctx.environment(), ctx.deploymentId(),
                ctx.generation(), ctx.orderEpoch(), ctx.routeId()));
        }
        SimOrderUpdate last = result.update();
        // A FAK never rests. Report its canceled remainder even if some levels traded.
        if (order.timeInForce() == SimTimeInForce.FAK && last.status() == SimOrderStatus.PARTIAL) {
            last = new SimOrderUpdate(last.clientOrderId(), last.instrumentId(), last.side(),
                SimOrderStatus.CANCELED, last.filledQty(), last.remainingQty(), last.avgPrice(),
                last.reason(), last.requestId(), last.strategyKey());
            publishUpdate(last);
        }
        remember(last);
        lastEventAt = System.currentTimeMillis();
        persist();
    }

    private void publishUpdate(SimOrderUpdate update) {
        DeployCtx ctx = ctx(update.clientOrderId());
        publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(update, updateSequence.incrementAndGet(), buffer, 0,
            config.accountId(), config.venueId(), ctx.environment(), ctx.deploymentId(),
            ctx.generation(), ctx.orderEpoch(), ctx.routeId()));
    }

    private DeployCtx ctx(long clientOrderId) {
        return deployCtx.getOrDefault(clientOrderId, DeployCtx.DEFAULT);
    }

    private void onCancel(CancelRequestV2Decoder request) {
        // P1-04: cancels are account- and fencing-scoped exactly like orders.
        if (!config.accountId().isBlank() && !config.accountId().equals(request.accountId())) {
            rejectCancel(request, "ACCOUNT_NOT_BOUND");
            return;
        }
        if (config.fencingToken() > 0 && request.fencingToken() != config.fencingToken()) {
            rejectCancel(request, "STALE_FENCING_TOKEN");
            return;
        }
        SimOrderUpdate update = exchange.cancel(request.clientOrderId());
        if (update.status() == SimOrderStatus.REJECTED) {
            rejectCancel(request, update.reason());
            return;
        }
        remember(update);
        publishUpdate(update);
        lastEventAt = System.currentTimeMillis();
        persist();
    }

    private void rejectCancel(CancelRequestV2Decoder request, String reason) {
        ordersRejected++;
        SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(), "",
            SimSide.BUY, SimOrderStatus.REJECTED, 0, 0, 0.0,
            "CANCEL_FAILED:" + reason, request.requestId(), "");
        publishUpdate(rejected);
    }

    private void reject(OrderRequestV2Decoder request, String reason) {
        ordersRejected++;
        SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(), request.instrumentId(),
            request.side() == com.quantlink.fin.sbe.Side.BUY ? SimSide.BUY : SimSide.SELL,
            SimOrderStatus.REJECTED, 0, request.qty(), 0.0, reason,
            request.requestId(), request.strategyKey());
        publishUpdate(rejected);
    }

    private boolean allowed(String account, String targetAgent, long fencingToken) {
        if (!config.accountId().isBlank() && !config.accountId().equals(account)) return false;
        if (!config.agentId().isBlank() && !config.agentId().equals(targetAgent)) return false;
        return config.fencingToken() <= 0 || config.fencingToken() == fencingToken;
    }

    private void writeHealth() {
        if (config.healthFile() == null) return;
        long now = System.currentTimeMillis();
        if (now - lastHealthAt < 1_000) return;
        lastHealthAt = now;
        try {
            Files.createDirectories(config.healthFile().toAbsolutePath().getParent());
            String json = "{\"venueId\":\"" + json(config.venueId())
                + "\",\"accountId\":\"" + json(config.accountId())
                + "\",\"sequence\":" + sequence
                + ",\"sequenceGap\":" + (store == null ? 0 : store.sequenceGap())
                + ",\"journalBytes\":" + (store == null ? 0 : store.journalBytes())
                + ",\"lastEventAt\":" + lastEventAt
                + ",\"journalLagMs\":0"
                + ",\"lastEventAgeMs\":" + Math.max(0, now - lastEventAt)
                + ",\"healthAt\":" + now
                + ",\"connected\":" + (marketData == null || marketData.isConnected())
                + ",\"reportConnected\":" + orderUpdates.isConnected()
                + ",\"orders\":" + exchange.openOrders().size()
                + ",\"positions\":" + exchange.positionsSnapshot().size()
                + ",\"duplicateOrders\":" + duplicateOrders
                + ",\"ordersReceived\":" + ordersReceived
                + ",\"ordersRejected\":" + ordersRejected
                + ",\"tradesFilled\":" + tradesFilled
                + ",\"marketDataTicks\":" + marketDataTicks
                + ",\"lastMatchLatencyMs\":" + nanosToMillis(lastMatchLatencyNanos)
                + ",\"maxMatchLatencyMs\":" + nanosToMillis(maxMatchLatencyNanos)
                + ",\"snapshotAgeMs\":" + (lastSnapshotAt == 0 ? 0 : now - lastSnapshotAt)
                + ",\"backpressureEvents\":" + backpressureEvents
                + ",\"persistenceErrors\":" + persistenceErrors
                + ",\"lastPersistenceError\":\"" + json(lastPersistenceError) + "\""
                + "}";
            Files.writeString(config.healthFile(), json, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            log.error("[sim-venue] health write failed", QuantLinkLog.event("fin.venue.system.sim_venue_gateway"), ex);
        }
    }

    private static String json(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void recordMatchLatency(long startNanos) {
        long latency = Math.max(0, System.nanoTime() - startNanos);
        lastMatchLatencyNanos = latency;
        if (latency > maxMatchLatencyNanos) maxMatchLatencyNanos = latency;
    }

    private static long nanosToMillis(long nanos) {
        return nanos / 1_000_000L;
    }

    private void remember(SimOrderUpdate update) {
        recentUpdates.remove(update.clientOrderId());
        recentUpdates.put(update.clientOrderId(), update);
        while (recentUpdates.size() > RECENT_ORDER_LIMIT) {
            Long oldest = recentUpdates.keySet().iterator().next();
            recentUpdates.remove(oldest);
        }
    }

    private void persist() {
        if (store == null) return;
        try {
            sequence++;
            store.save(VenueStore.capture(config.accountId(), sequence, exchange));
            lastSnapshotAt = System.currentTimeMillis();
        } catch (IOException ex) {
            persistenceErrors++;
            lastPersistenceError = ex.getMessage() == null ? "persistence failed" : ex.getMessage();
            log.error("[sim-venue] persistence failed: {}", lastPersistenceError, QuantLinkLog.event("fin.venue.system.sim_venue_gateway"));
        }
    }

    private void publish(Publication publication, UnsafeBuffer src, int length) {
        long deadline = System.nanoTime() + PUBLISH_TIMEOUT_NANOS;
        while (publication.offer(src, 0, length) < 0) {
            if (System.nanoTime() >= deadline) {
                backpressureEvents++;
                log.error("[sim-venue] publication backpressure: {} stream={}", publication.channel(), publication.streamId(), QuantLinkLog.event("fin.venue.system.sim_venue_gateway"));
                return;
            }
            idle.idle();
        }
    }

    private static String offset(Offset offset) {
        return switch (offset) {
            case CLOSE -> "CLOSE";
            case CLOSE_TODAY -> "CLOSE_TODAY";
            case CLOSE_YESTERDAY -> "CLOSE_YESTERDAY";
            default -> "OPEN";
        };
    }

    private static SimTimeInForce tif(com.quantlink.fin.sbe.TimeInForce tif) {
        return switch (tif) {
            case FAK -> SimTimeInForce.FAK;
            case FOK -> SimTimeInForce.FOK;
            case IOC -> SimTimeInForce.IOC;
            default -> SimTimeInForce.DAY;
        };
    }

    @Override
    public void close() {
        if (marketData != null) marketData.close();
        orderRequests.close();
        cancelRequests.close();
        orderUpdates.close();
        trades.close();
        positionSnapshots.close();
        accountSnapshots.close();
    }
}
