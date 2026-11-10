package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

public final class MarketDataPublisher implements AutoCloseable {
    private final Publication publication;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public MarketDataPublisher(Aeron aeron) {
        this(aeron, AeronStreams.CHANNEL, AeronStreams.MARKET_DATA);
    }

    public MarketDataPublisher(Aeron aeron, String channel, int streamId) {
        this.publication = aeron.addPublication(channel, streamId);
    }

    public long publish(MarketDataMessage message) {
        int length = MarketDataCodec.encode(message, buffer, 0);
        long result = Publication.NOT_CONNECTED;
        for (int attempt = 0; attempt < 100; attempt++) {
            result = publication.offer(buffer, 0, length);
            if (result >= 0) {
                return result;
            }
            if (result == Publication.NOT_CONNECTED || result == Publication.CLOSED) {
                // A stopped/restarted consumer must never wedge the feed thread.
                // Drop this sample; the next tick will retry.
                return result;
            }
            idle.idle();
        }
        return result;
    }

    @Override
    public void close() {
        publication.close();
    }
}
