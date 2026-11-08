package com.quantlink.fin.sim;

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
    private final SimExchange exchange;
    private final String boundAccount;
    private final MarketDataSubscriber marketData;
    private final Subscription orderRequests;
    private final Subscription cancelRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final Path snapshotFile;
    private volatile long lastSnapshotAt;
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
        this.snapshotFile = snapshotFile;
        this.boundAccount = boundAccount == null ? "" : boundAccount;
        this.exchange = exchange;
        this.marketData = new MarketDataSubscriber(aeron);
        this.orderRequests = aeron.addSubscription(AeronStreams.CHANNEL, orderStream);
        this.cancelRequests = aeron.addSubscription(AeronStreams.CHANNEL, cancelStream);
        this.orderUpdates = aeron.addPublication(AeronStreams.CHANNEL, updateStream);
        this.trades = aeron.addPublication(AeronStreams.CHANNEL, tradeStream);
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
            if (!boundAccount.isBlank() && !request.accountId().isBlank()
                && !boundAccount.equals(request.accountId())) {
                SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(),
                    request.instrumentId(), request.side(), SimOrderStatus.REJECTED,
                    0, request.qty(), 0.0, "ACCOUNT_NOT_BOUND",
                    request.requestId(), request.strategyKey());
                publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(rejected, buffer, 0));
                processed[0]++;
                return;
            }
            SimExchange.SimResult result = exchange.submitOrder(request, System.nanoTime());
            publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(result.update(), buffer, 0));
            for (SimFill fill : result.fills()) {
                publish(trades, buffer, SimOrderCodec.encodeTrade(fill, buffer, 0));
            }
            processed[0]++;
        }, fragmentLimit);
        cancelRequests.poll((b, offset, length, header) -> {
            CancelRequestDecoder request = new CancelRequestDecoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            SimOrderUpdate update = exchange.cancel(request.clientOrderId());
            System.out.println("[sim-exchange] cancel id=" + request.clientOrderId()
                + " -> " + update.status());
            publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(update, buffer, 0));
            processed[0]++;
        }, fragmentLimit);
        writeSnapshot();
        return processed[0];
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
        json.append("{\"ts\":").append(now).append(",\"orders\":[");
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
                .append(",\"remaining\":").append(order.remaining())
                .append(",\"strategyKey\":\"").append(escape(request.strategyKey()))
                .append("\"}");
        }
        json.append("],\"positions\":[");
        first = true;
        for (SimExchange.SimPosition position : exchange.positionsSnapshot()) {
            if (!first) json.append(',');
            first = false;
            json.append("{\"instrumentId\":\"").append(escape(position.instrumentId()))
                .append("\",\"netQty\":").append(position.netQty())
                .append(",\"avgPrice\":").append(position.avgPrice()).append('}');
        }
        json.append("]}");
        try {
            Files.createDirectories(snapshotFile.toAbsolutePath().getParent());
            Path tmp = snapshotFile.resolveSibling(snapshotFile.getFileName() + ".tmp");
        Files.writeString(tmp, json.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, snapshotFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            System.err.println("[sim-exchange] snapshot write failed: " + ex.getMessage());
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void publish(Publication publication, UnsafeBuffer src, int length) {
        long result;
        do {
            result = publication.offer(src, 0, length);
            if (result < 0) {
                idle.idle();
            }
        } while (result < 0);
    }

    @Override
    public void close() {
        marketData.close();
        orderRequests.close();
        cancelRequests.close();
        orderUpdates.close();
        trades.close();
    }
}
