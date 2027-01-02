package com.quantlink.fin.sim;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AccountSnapshotPublisher;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.sbe.CancelRequestDecoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.BusySpinIdleStrategy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.agrona.concurrent.UnsafeBuffer;

public final class SimExchangeAeronGateway implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SimExchangeAeronGateway.class);

    private final SimExchange exchange;
    private final String boundAccount;
    private final String boundAgentId;
    private final long expectedFencingToken;
    private final MarketDataSubscriber marketData;
    private final Subscription orderRequests;
    private final Subscription cancelRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final Path snapshotFile;
    private final Path updateSequenceFile;
    private final Path orderDedupFile;
    private final java.util.Set<Long> seenOrderIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Set<Long> pendingCancels = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.atomic.AtomicLong updateSequence =
        new java.util.concurrent.atomic.AtomicLong();
    private final AccountSnapshotPublisher accountSnapshots;
    private volatile long lastSnapshotAt;
    private volatile long lastAccountSnapshotAt;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange) {
        this(aeron, exchange, AeronStreams.ORDER_REQUEST, AeronStreams.CANCEL_REQUEST,
            AeronStreams.ORDER_UPDATE, AeronStreams.TRADE, null, "");
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int updateStream, int tradeStream) {
        this(aeron, exchange, orderStream, AeronStreams.CANCEL_REQUEST,
            updateStream, tradeStream, null, "");
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int cancelStream,
                                    int updateStream, int tradeStream) {
        this(aeron, exchange, orderStream, cancelStream, updateStream, tradeStream, null, "");
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int cancelStream,
                                    int updateStream, int tradeStream,
                                    Path snapshotFile) {
        this(aeron, exchange, orderStream, cancelStream, updateStream, tradeStream,
            snapshotFile, "");
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int cancelStream,
                                    int updateStream, int tradeStream,
                                    Path snapshotFile, String boundAccount) {
        this(aeron, exchange, orderStream, cancelStream, updateStream, tradeStream,
            snapshotFile, boundAccount, "", 0);
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int cancelStream,
                                    int updateStream, int tradeStream,
                                    Path snapshotFile, String boundAccount,
                                    String boundAgentId, long expectedFencingToken) {
        this.snapshotFile = snapshotFile;
        this.updateSequenceFile = snapshotFile == null ? null
            : snapshotFile.resolveSibling(snapshotFile.getFileName() + ".update-seq");
        this.orderDedupFile = snapshotFile == null ? null
            : snapshotFile.resolveSibling(snapshotFile.getFileName() + ".orders");
        loadUpdateSequence();
        loadSeenOrderIds();
        this.boundAccount = boundAccount == null ? "" : boundAccount;
        this.boundAgentId = boundAgentId == null ? "" : boundAgentId;
        this.expectedFencingToken = expectedFencingToken;
        this.exchange = exchange;
        this.marketData = new MarketDataSubscriber(aeron);
        this.orderRequests = aeron.addSubscription(AeronStreams.CHANNEL, orderStream);
        this.cancelRequests = aeron.addSubscription(AeronStreams.CHANNEL, cancelStream);
        this.orderUpdates = aeron.addPublication(AeronStreams.CHANNEL, updateStream);
        this.trades = aeron.addPublication(AeronStreams.CHANNEL, tradeStream);
        this.accountSnapshots = new AccountSnapshotPublisher(aeron);
    }

    public boolean isConnected() {
        return marketData.isConnected() && orderRequests.isConnected()
            && orderUpdates.isConnected() && trades.isConnected();
    }

    public int poll(int fragmentLimit) {
        marketData.poll(this::onMarketData, fragmentLimit);
        int[] processed = {0};
        orderRequests.poll((b, offset, length, header) -> {
            SimOrderRequest request = SimOrderCodec.decodeRequest(b, offset, length);
            if (!seenOrderIds.add(request.clientOrderId())) {
                // Aeron IPC can re-deliver the current term when the venue
                // restarts. A clientOrderId is idempotent: never resurrect a
                // canceled order or double-fill a replayed request.
                processed[0]++;
                return;
            }
            rememberOrderId(request.clientOrderId());
            if (pendingCancels.remove(request.clientOrderId())) {
                // The cancel overtook the order request on a separate Aeron
                // stream. Do not create a resting order that was already
                // canceled by the strategy.
                SimOrderUpdate canceled = new SimOrderUpdate(request.clientOrderId(),
                    request.instrumentId(), request.side(), SimOrderStatus.CANCELED,
                    0, request.qty(), 0.0, "canceled before order arrival",
                    request.requestId(), request.strategyKey());
                publishUpdate(canceled);
                processed[0]++;
                return;
            }
            String rejectReason = null;
            if (!boundAccount.isBlank() && !request.accountId().isBlank()
                && !boundAccount.equals(request.accountId())) {
                rejectReason = "ACCOUNT_NOT_BOUND";
            } else if (!boundAgentId.isBlank() && !request.targetAgentId().isBlank()
                && !boundAgentId.equals(request.targetAgentId())) {
                rejectReason = "WRONG_AGENT";
            } else if (expectedFencingToken > 0
                && request.fencingToken() != expectedFencingToken) {
                rejectReason = "STALE_FENCING_TOKEN";
            }
            if (rejectReason != null) {
                SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(),
                    request.instrumentId(), request.side(), SimOrderStatus.REJECTED,
                    0, request.qty(), 0.0, rejectReason,
                    request.requestId(), request.strategyKey());
                publishUpdate(rejected);
                processed[0]++;
                return;
            }
            SimExchange.SimResult result = exchange.submitOrder(request, System.nanoTime());
            publishUpdate(result.update());
            for (SimFill fill : result.fills()) {
                publish(trades, buffer, SimOrderCodec.encodeTrade(fill, buffer, 0));
            }
            processed[0]++;
        }, fragmentLimit);
        cancelRequests.poll((b, offset, length, header) -> {
            CancelRequestDecoder request = new CancelRequestDecoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            SimOrderUpdate update = exchange.cancel(request.clientOrderId());
            log.info("[sim-exchange] cancel id={} -> {}", request.clientOrderId(), update.status(), QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_gateway"));
            publishUpdate(update);
            processed[0]++;
        }, fragmentLimit);
        writeSnapshot();
        publishAccountSnapshot();
        return processed[0];
    }

    private void publishAccountSnapshot() {
        if (boundAccount.isBlank()) return;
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
        accountSnapshots.publish(boundAccount, equity, equity, 0, 0,
            account.fees(), account.realisedPnl(), positionProfit, 0, 0,
            System.currentTimeMillis() * 1_000_000L);
    }

    private void publishUpdate(SimOrderUpdate update) {
        publish(orderUpdates, buffer,
            SimOrderCodec.encodeUpdate(update, nextUpdateSequence(), buffer, 0));
    }

    private long nextUpdateSequence() {
        long sequence = updateSequence.incrementAndGet();
        if (updateSequenceFile != null) {
            try {
                Files.writeString(updateSequenceFile, Long.toString(sequence),
                    StandardCharsets.UTF_8);
            } catch (IOException ex) {
                log.error("[sim-exchange] update sequence persist failed: {}", ex.getMessage(), QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_gateway"));
            }
        }
        return sequence;
    }

    private void loadSeenOrderIds() {
        if (orderDedupFile == null || !Files.isRegularFile(orderDedupFile)) return;
        try {
            for (String line : Files.readAllLines(orderDedupFile, StandardCharsets.UTF_8)) {
                String value = line.trim();
                if (!value.isEmpty()) {
                    try { seenOrderIds.add(Long.parseLong(value)); } catch (NumberFormatException ignored) { }
                }
            }
        } catch (IOException ex) {
            log.error("[sim-exchange] order dedup load failed: {}", ex.getMessage(), QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_gateway"));
        }
    }

    private void rememberOrderId(long clientOrderId) {
        if (orderDedupFile == null) return;
        try {
            Files.createDirectories(orderDedupFile.toAbsolutePath().getParent());
            Files.writeString(orderDedupFile, clientOrderId + System.lineSeparator(),
                StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException ex) {
            log.error("[sim-exchange] order dedup persist failed: {}", ex.getMessage(), QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_gateway"));
        }
    }

    private void loadUpdateSequence() {
        if (updateSequenceFile == null || !Files.isRegularFile(updateSequenceFile)) return;
        try {
            updateSequence.set(Long.parseLong(Files.readString(updateSequenceFile).trim()));
        } catch (Exception ex) {
            log.error("[sim-exchange] update sequence load failed: {}", ex.getMessage(), QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_gateway"));
        }
    }

    private void onMarketData(MarketDataMessage message) {
        exchange.updateMarketData(new SimMarketData(
            message.instrumentId(),
            message.bidPrices(),
            message.bidQtys(),
            message.askPrices(),
            message.askQtys()
        ));
    }

    private void writeSnapshot() {
        if (snapshotFile == null) return;
        long now = System.currentTimeMillis();
        if (now - lastSnapshotAt < 1000) return;
        lastSnapshotAt = now;
        StringBuilder json = new StringBuilder(4096);
        SimExchange.SimAccount account = exchange.account();
        json.append("{\"ts\":").append(now)
            .append(",\"cash\":").append(account.cash())
            .append(",\"fees\":").append(account.fees())
            .append(",\"orders\":[");
        boolean first = true;
        for (SimExchange.OpenOrder order : exchange.openOrders()) {
            if (!first) json.append(',');
            first = false;
            SimOrderRequest request = order.request();
            json.append("{\"clientOrderId\":").append(request.clientOrderId())
                .append(",\"instrumentId\":\"").append(escape(request.instrumentId()))
                .append("\",\"side\":\"").append(request.side() == SimSide.BUY ? "B" : "S")
                .append("\",\"price\":").append(request.price())
                .append(",\"qty\":").append(request.qty())
                .append(",\"filled\":").append(order.filled())
                .append(",\"remaining\":").append(order.remaining())
                .append(",\"strategyKey\":\"").append(escape(request.strategyKey()))
                .append("\",\"accountId\":\"").append(escape(request.accountId()))
                .append("\",\"offset\":\"").append(escape(request.offset()))
                .append("\",\"timeInForce\":\"").append(request.timeInForce().name())
                .append("\",\"market\":").append(request.market())
                .append(",\"requestId\":\"").append(escape(request.requestId()))
                .append("\"}");
        }
        json.append("],\"positions\":[");
        first = true;
        for (SimExchange.SimPosition position : exchange.positionsSnapshot()) {
            if (!first) json.append(',');
            first = false;
            json.append("{\"instrumentId\":\"").append(escape(position.instrumentId()))
                .append("\",\"netQty\":").append(position.netQty())
                .append(",\"avgPrice\":").append(position.avgPrice())
                .append(",\"realisedPnl\":").append(exchange.realisedPnl(position.instrumentId()))
                .append(",\"todayLong\":").append(position.todayLong())
                .append(",\"todayShort\":").append(position.todayShort())
                .append(",\"yesterdayLong\":").append(position.yesterdayLong())
                .append(",\"yesterdayShort\":").append(position.yesterdayShort())
                .append('}');
        }
        json.append("]}");
        try {
            Files.createDirectories(snapshotFile.toAbsolutePath().getParent());
            Path tmp = snapshotFile.resolveSibling(snapshotFile.getFileName() + ".tmp");
        Files.writeString(tmp, json.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, snapshotFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            log.error("[sim-exchange] snapshot write failed", QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_gateway"), ex);
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void publish(Publication publication, UnsafeBuffer src, int length) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        long result;
        while ((result = publication.offer(src, 0, length)) < 0) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("Aeron backpressure on stream "
                    + publication.streamId() + " for more than 5s");
            }
            idle.idle();
        }
    }

    @Override
    public void close() {
        marketData.close();
        orderRequests.close();
        cancelRequests.close();
        orderUpdates.close();
        trades.close();
        accountSnapshots.close();
    }
}
