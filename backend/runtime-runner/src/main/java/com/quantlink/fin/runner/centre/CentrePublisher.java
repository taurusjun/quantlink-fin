package com.quantlink.fin.runner.centre;

import com.quantlink.fin.aeron.AeronStreams;
import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.UnsafeBuffer;

import java.nio.ByteBuffer;

/** Publishes centre and instant-curve frames on {@link AeronStreams#CENTRE_FRAME}; owned by the centre service's centre thread. */
public final class CentrePublisher extends CentreLink {
    private final CentreFrameCodec codec = new CentreFrameCodec();
    private final InstantCurveFrameCodec instantCodec = new InstantCurveFrameCodec();
    private final UnsafeBuffer buffer = new UnsafeBuffer(ByteBuffer.allocateDirect(CentreFrameCodec.MAX_LENGTH));
    private Publication publication;

    public CentrePublisher(String aeronDir) {
        super(aeronDir, "centre publisher");
    }

    @Override
    void open(Aeron aeron) {
        publication = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.CENTRE_FRAME);
    }

    @Override
    void drop() {
        if (publication != null) publication.close();
        publication = null;
    }

    /**
     * @return true once the frame is in the stream; false when there is no driver, no reader is
     *         connected or the stream stayed back-pressured: the next minute's frame carries the
     *         same state
     */
    public boolean publish(CentreFrame frame) {
        return connected() && offer(codec.encode(frame, buffer, 0));
    }

    /** As {@link #publish(CentreFrame)}; a lost curve is replaced by the next one seconds later. */
    public boolean publish(InstantCurveFrame frame) {
        return connected() && offer(instantCodec.encode(frame, buffer, 0));
    }

    private boolean offer(int length) {
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                long result = publication.offer(buffer, 0, length);
                if (result > 0) return true;
                if (result == Publication.NOT_CONNECTED) return false;
                if (result == Publication.CLOSED || result == Publication.MAX_POSITION_EXCEEDED) {
                    fail();
                    return false;
                }
                Thread.onSpinWait();
            }
        } catch (RuntimeException ex) {
            fail();
        }
        return false;
    }
}
