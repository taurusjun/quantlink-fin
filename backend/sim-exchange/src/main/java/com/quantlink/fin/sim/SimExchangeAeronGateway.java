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
import org.agrona.concurrent.UnsafeBuffer;

public final class SimExchangeAeronGateway implements AutoCloseable {
    private final SimExchange exchange;
    private final MarketDataSubscriber marketData;
    private final Subscription orderRequests;
    private final Subscription cancelRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange) {
        this(aeron, exchange, AeronStreams.ORDER_REQUEST, AeronStreams.CANCEL_REQUEST,
            AeronStreams.ORDER_UPDATE, AeronStreams.TRADE);
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int updateStream, int tradeStream) {
        this(aeron, exchange, orderStream, AeronStreams.CANCEL_REQUEST,
            updateStream, tradeStream);
    }

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange,
                                    int orderStream, int cancelStream,
                                    int updateStream, int tradeStream) {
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
            publish(orderUpdates, buffer, SimOrderCodec.encodeUpdate(update, buffer, 0));
            processed[0]++;
        }, fragmentLimit);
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
