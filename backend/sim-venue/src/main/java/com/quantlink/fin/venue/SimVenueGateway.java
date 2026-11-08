package com.quantlink.fin.venue;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.sbe.CancelRequestDecoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestDecoder;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimOrderUpdate;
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

/** Formal Aeron/SBE boundary of a standalone simulated venue. */
public final class SimVenueGateway implements AutoCloseable {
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
        String mdOutChannel,
        int mdOutStream,
        Path snapshotFile,
        Path journalFile,
        Path healthFile
    ) {
    }

    private final Config config;
    private final SimExchange exchange;
    private final VenueStore store;
    private final MarketDataSubscriber marketData;
    private final MarketDataPublisher marketDataOut;
    private final Subscription orderRequests;
    private final Subscription cancelRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[8192]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();
    private long sequence;
    private volatile long lastEventAt = System.currentTimeMillis();
    private volatile long lastHealthAt;

    public SimVenueGateway(Aeron aeron, SimExchange exchange, VenueStore store, Config config) {
        this.config = config;
        this.exchange = exchange;
        this.store = store;
        this.sequence = store == null || store.latest() == null ? 0 : store.latest().sequence();
        this.marketData = new MarketDataSubscriber(aeron, config.mdChannel(), config.mdStream());
        this.marketDataOut = config.mdOutStream() > 0
            ? new MarketDataPublisher(aeron, config.mdOutChannel(), config.mdOutStream()) : null;
        this.orderRequests = aeron.addSubscription(config.orderChannel(), config.orderStream());
        this.cancelRequests = aeron.addSubscription(config.cancelChannel(), config.cancelStream());
        this.orderUpdates = aeron.addPublication(config.updateChannel(), config.updateStream());
        this.trades = aeron.addPublication(config.tradeChannel(), config.tradeStream());
    }

    public boolean isConnected() {
        return marketData.isConnected() && orderRequests.isConnected()
            && cancelRequests.isConnected() && orderUpdates.isConnected()
            && trades.isConnected();
    }

    public int poll(int fragmentLimit) {
        int work = marketData.poll(this::onMarketData, fragmentLimit);
        int[] orders = {0};
        orderRequests.poll((b, offset, length, header) -> {
            OrderRequestDecoder request = new OrderRequestDecoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            onOrder(request);
            orders[0]++;
        }, fragmentLimit);
        int[] cancels = {0};
        cancelRequests.poll((b, offset, length, header) -> {
            CancelRequestDecoder request = new CancelRequestDecoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            onCancel(request);
            cancels[0]++;
        }, fragmentLimit);
        writeHealth();
        return work + orders[0] + cancels[0];
    }

    private void onMarketData(MarketDataMessage message) {
        java.util.List<SimExchange.SimResult> results = exchange.updateMarketData(
            new com.quantlink.fin.sim.SimMarketData(
                message.instrumentId(), message.bidPrices(), message.bidQtys(),
                message.askPrices(), message.askQtys()));
        if (marketDataOut != null) {
            marketDataOut.publish(message);
        }
        for (SimExchange.SimResult result : results) {
            publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(result.update(), buffer, 0));
            for (SimFill fill : result.fills()) {
                publish(trades, buffer, SimOrderCodec.encodeTrade(fill, buffer, 0));
            }
        }
        if (!results.isEmpty()) {
            lastEventAt = System.currentTimeMillis();
            persist();
        }
    }

    private void onOrder(OrderRequestDecoder request) {
        String account = request.accountId();
        if (!allowed(account, request.targetAgentId(), request.fencingToken())) {
            reject(request, "ACCOUNT_AGENT_OR_FENCING_MISMATCH");
            return;
        }
        SimOrderRequest order = new SimOrderRequest(
            request.clientOrderId(), request.instrumentId(),
            request.side() == com.quantlink.fin.sbe.Side.BUY ? SimSide.BUY : SimSide.SELL,
            request.price(), request.qty(), request.orderType() == com.quantlink.fin.sbe.OrderType.MARKET,
            tif(request.timeInForce()), request.requestId(), request.strategyKey(),
            account, offset(request.offsetFlag()));
        SimExchange.SimResult result = exchange.submitOrder(order, System.nanoTime());
        publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(result.update(), buffer, 0));
        for (SimFill fill : result.fills()) {
            publish(trades, buffer, SimOrderCodec.encodeTrade(fill, buffer, 0));
        }
        lastEventAt = System.currentTimeMillis();
        persist();
    }

    private void onCancel(CancelRequestDecoder request) {
        if (!config.accountId().isBlank() && !config.accountId().equals(request.accountId())) {
            SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(), "",
                SimSide.BUY, SimOrderStatus.REJECTED, 0, 0, 0.0,
                "ACCOUNT_NOT_BOUND", request.requestId(), "");
            publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(rejected, buffer, 0));
            return;
        }
        SimOrderUpdate update = exchange.cancel(request.clientOrderId());
        publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(update, buffer, 0));
        lastEventAt = System.currentTimeMillis();
        persist();
    }

    private void reject(OrderRequestDecoder request, String reason) {
        SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(), request.instrumentId(),
            request.side() == com.quantlink.fin.sbe.Side.BUY ? SimSide.BUY : SimSide.SELL,
            SimOrderStatus.REJECTED, 0, request.qty(), 0.0, reason,
            request.requestId(), request.strategyKey());
        publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(rejected, buffer, 0));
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
                + ",\"connected\":" + marketData.isConnected()
                + ",\"reportConnected\":" + orderUpdates.isConnected()
                + ",\"orders\":" + exchange.openOrders().size()
                + ",\"positions\":" + exchange.positionsSnapshot().size()
                + "}";
            Files.writeString(config.healthFile(), json, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            System.err.println("[sim-venue] health write failed: " + ex.getMessage());
        }
    }

    private static String json(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void persist() {
        if (store == null) return;
        try {
            sequence++;
            store.save(VenueStore.capture(config.accountId(), sequence, exchange));
        } catch (IOException ex) {
            System.err.println("[sim-venue] persistence failed: " + ex.getMessage());
        }
    }

    private void publish(Publication publication, UnsafeBuffer src, int length) {
        while (publication.offer(src, 0, length) < 0) {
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
        marketData.close();
        if (marketDataOut != null) marketDataOut.close();
        orderRequests.close();
        cancelRequests.close();
        orderUpdates.close();
        trades.close();
    }
}
