package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sbe.CancelRequestV2Decoder;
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
    private final java.util.concurrent.atomic.AtomicLong updateSequence =
        new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis() * 1_000_000L);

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
            publish(orderUpdates, SimOrderCodec.encodeUpdate(result.result().update(), updateSequence.incrementAndGet(), buffer, 0));
            for (SimFill fill : result.result().fills()) {
                publish(trades, SimOrderCodec.encodeTrade(fill, buffer, 0));
            }
            orders[0]++;
        }, fragmentLimit);
        int[] cancels = {0};
        cancelRequests.poll((b, offset, length, header) -> {
            CancelRequestV2Decoder decoder = new CancelRequestV2Decoder()
                .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
            publish(orderUpdates, SimOrderCodec.encodeUpdate(core.cancel(decoder.clientOrderId()), updateSequence.incrementAndGet(), buffer, 0));
            cancels[0]++;
        }, fragmentLimit);
        return md + orders[0] + cancels[0];
    }

    private void publish(Publication publication, int length) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        long result;
        while ((result = publication.offer(buffer, 0, length)) < 0) {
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
    }
}
