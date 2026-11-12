package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

public final class MarketDataPublisher implements AutoCloseable {
    private final Publication publication;
    private volatile long lastResult;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public MarketDataPublisher(Aeron aeron) {
        this(aeron, AeronStreams.CHANNEL, AeronStreams.MARKET_DATA);
    }

    public MarketDataPublisher(Aeron aeron, String channel, int streamId) {
        this.publication = aeron.addPublication(channel, streamId);
    }

    /** Last offer result (negative Aeron code when the sample was dropped). */
    public long lastResult() {
        return lastResult;
    }

    /** Publication state captured when a reset is needed. */
    public String diagnostics() {
        return "connected=" + publication.isConnected()
            + " pos=" + publication.position()
            + " termBufferLength=" + publication.termBufferLength()
            + " channel=" + publication.channel()
            + " stream=" + publication.streamId();
    }

    public long publishV2(MarketDataMessage message, String venueId, String exchange,
                          long sourceSessionId, long sourcePublicationEpoch, long seq,
                          long publishTime, String environment) {
        int length = MarketDataCodec.encodeV2(message, venueId, exchange, sourceSessionId,
            sourcePublicationEpoch, seq, publishTime, environment, buffer, 0);
        return offer(length);
    }

    public long publishReplay(MarketDataMessage message, String venueId, String exchange,
                              long sourceSessionId, long sourcePublicationEpoch, long seq,
                              long publishTime, String environment, long replayEpoch,
                              String replaySessionId, long recordingId, long framePosition,
                              String engineId) {
        int length = MarketDataCodec.encodeV2(message, venueId, exchange, sourceSessionId,
            sourcePublicationEpoch, seq, publishTime, environment, replayEpoch,
            replaySessionId, recordingId, framePosition, engineId, buffer, 0);
        return offer(length);
    }

    public long publish(MarketDataMessage message) {
        int length = MarketDataCodec.encode(message, buffer, 0);
        return offer(length);
    }

    private long offer(int length) {
        long result = Publication.NOT_CONNECTED;
        for (int attempt = 0; attempt < 100; attempt++) {
            result = publication.offer(buffer, 0, length);
            if (result >= 0) {
                lastResult = result;
                return result;
            }
            if (result == Publication.NOT_CONNECTED || result == Publication.CLOSED) {
                // A stopped/restarted consumer must never wedge the feed thread.
                // Drop this sample; the next tick will retry.
                lastResult = result;
                return result;
            }
            idle.idle();
        }
        lastResult = result;
        return result;
    }

    @Override
    public void close() {
        publication.close();
    }
}
