package com.quantlink.fin.sim;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

public final class SimExchangeAeronGateway implements AutoCloseable {
    private final SimExchange exchange;
    private final MarketDataSubscriber marketData;
    private final Subscription orderRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public SimExchangeAeronGateway(Aeron aeron, SimExchange exchange) {
        this.exchange = exchange;
        this.marketData = new MarketDataSubscriber(aeron);
        this.orderRequests = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
        this.orderUpdates = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
        this.trades = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.TRADE);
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
        orderUpdates.close();
        trades.close();
    }
}
