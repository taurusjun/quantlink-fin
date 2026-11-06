package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sbe.CancelRequestDecoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sim.SimOrderRequest;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

public final class OrsAeronGateway implements AutoCloseable {
    private final OrsCore core;
    private final MarketDataSubscriber marketData;
    private final Subscription orderRequests;
    private final Subscription cancelRequests;
    private final Publication orderUpdates;
    private final Publication trades;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public OrsAeronGateway(Aeron aeron, OrsCore core) {
        this.core = core;
        this.marketData = new MarketDataSubscriber(aeron);
        this.orderRequests = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
        this.cancelRequests = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.CANCEL_REQUEST);
        this.orderUpdates = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
        this.trades = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.TRADE);
    }

    public boolean isConnected() {
        return marketData.isConnected() && orderRequests.isConnected()
            && orderUpdates.isConnected() && trades.isConnected();
    }

    public int poll(int fragmentLimit) {
        int md = marketData.poll(core::onMarketData, fragmentLimit);
        int[] orders = {0};
        orderRequests.poll((b, offset, length, header) -> {
            SimOrderRequest request = SimOrderCodec.decodeRequest(b, offset, length);
            OrsCore.RouteResult result = core.submit(request, System.nanoTime());
            publish(orderUpdates, SimOrderCodec.encodeUpdate(result.result().update(), buffer, 0));
            for (SimFill fill : result.result().fills()) {
                publish(trades, SimOrderCodec.encodeTrade(fill, buffer, 0));
            }
            orders[0]++;
        }, fragmentLimit);
        int[] cancels = {0};
        cancelRequests.poll((b, offset, length, header) -> {
            CancelRequestDecoder decoder = new CancelRequestDecoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            publish(orderUpdates, SimOrderCodec.encodeUpdate(core.cancel(decoder.clientOrderId()), buffer, 0));
            cancels[0]++;
        }, fragmentLimit);
        return md + orders[0] + cancels[0];
    }

    private void publish(Publication publication, int length) {
        long result;
        do {
            result = publication.offer(buffer, 0, length);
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
