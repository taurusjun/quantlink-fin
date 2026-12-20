package com.quantlink.fin.runner.centre;

import com.quantlink.fin.aeron.AeronStreams;
import io.aeron.Aeron;
import io.aeron.Subscription;
import io.aeron.logbuffer.FragmentHandler;

import java.util.function.Consumer;

/**
 * Reads centre frames from {@link AeronStreams#CENTRE_FRAME}. {@link #poll} runs on the
 * caller's own reader thread, which hands each frame on; a missing driver only means no
 * frames until it is back.
 */
public final class CentreSubscriber extends CentreLink {
    private static final int FRAGMENTS = 16;

    private final FragmentHandler handler;
    private Subscription subscription;

    public CentreSubscriber(String aeronDir, Consumer<CentreFrame> listener) {
        super(aeronDir, "centre reader");
        CentreFrameCodec codec = new CentreFrameCodec();
        this.handler = (buffer, offset, length, header) -> {
            CentreFrame frame = codec.decode(buffer, offset);
            if (frame != null) listener.accept(frame);
        };
    }

    @Override
    void open(Aeron aeron) {
        subscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.CENTRE_FRAME);
    }

    @Override
    void drop() {
        if (subscription != null) subscription.close();
        subscription = null;
    }

    /** @return the number of fragments read; 0 also while there is no driver */
    public int poll() {
        if (!connected()) return 0;
        try {
            return subscription.poll(handler, FRAGMENTS);
        } catch (RuntimeException ex) {
            fail();
            return 0;
        }
    }
}
