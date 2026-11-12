package com.quantlink.fin.indicator.slice;

import io.aeron.Aeron;
import io.aeron.Image;
import io.aeron.Subscription;
import io.aeron.archive.client.AeronArchive;
import io.aeron.logbuffer.FragmentHandler;
import org.agrona.DirectBuffer;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Real Aeron Archive replay adapter.
 *
 * <p>This class is intentionally thin: it replays a recording into a
 * dedicated channel/stream and decodes each fragment through the supplied
 * decoder. It must never replay stream 1001 back into live 1001.</p>
 */
public final class AeronArchiveAdapter implements Archive, AutoCloseable {
    @FunctionalInterface
    public interface EventDecoder {
        MarketEvent decode(DirectBuffer buffer, int offset, int length,
                           long position, int sessionId);
    }

    private final Aeron aeron;
    private final AeronArchive archive;
    private final String replayChannel;
    private final int replayStream;
    private final int sourceStream;
    private final EventDecoder decoder;
    private Subscription replaySubscription;
    private long firstPosition;

    public AeronArchiveAdapter(Aeron aeron, AeronArchive archive,
                               String replayChannel, int replayStream,
                               int sourceStream, EventDecoder decoder) {
        if (sourceStream == replayStream) {
            throw new IllegalArgumentException("replay stream must differ from live source stream");
        }
        this.aeron = aeron;
        this.archive = archive;
        this.replayChannel = replayChannel;
        this.replayStream = replayStream;
        this.sourceStream = sourceStream;
        this.decoder = decoder;
    }

    @Override
    public void replay(long recordingId, long fromPosition, long toPositionExclusive,
                       Consumer<MarketEvent> consumer) {
        if (toPositionExclusive <= fromPosition) return;
        if (replaySubscription == null) {
            replaySubscription = aeron.addSubscription(replayChannel, replayStream);
        }
        long length = toPositionExclusive - fromPosition;
        long replaySession = archive.startReplay(recordingId, fromPosition, length,
            replayChannel, replayStream);
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        try {
            FragmentHandler handler = (buffer, offset, len, header) -> {
                long position = header.position();
                if (position >= fromPosition && position < toPositionExclusive) {
                    MarketEvent event = decoder.decode(buffer, offset, len, position,
                        header.sessionId());
                    if (event != null) consumer.accept(event);
                }
            };
            while (true) {
                int fragments = replaySubscription.poll(handler, 1);
                if (subscriptionPosition() >= toPositionExclusive) break;
                if (fragments == 0) {
                    if (replaySession == AeronArchive.NULL_POSITION
                        || System.nanoTime() > deadline) {
                        throw new IllegalStateException("archive replay timed out at "
                            + subscriptionPosition() + " target=" + toPositionExclusive);
                    }
                    Thread.onSpinWait();
                }
            }
        } finally {
            archive.stopReplay(replaySession);
        }
    }

    @Override
    public StreamCut lastCut() {
        AtomicReference<StreamCut> result = new AtomicReference<>(
            new StreamCut(-1, sourceStream, 0, 0, 0, 0));
        archive.listRecordingsForUri(0, 100, "aeron:ipc", sourceStream,
            (controlSessionId, correlationId, id, startTimestamp, stopTimestamp,
             startPosition, stopPosition, initialTermId, segmentFileLength,
             termBufferLength, mtuLength, sessionId, streamId, strippedChannel,
             originalChannel, sourceIdentity) -> {
                if (stopPosition == AeronArchive.NULL_POSITION
                    || stopPosition <= startPosition) return;
                if (id > result.get().recordingId()) {
                    firstPosition = startPosition;
                    result.set(new StreamCut(id, streamId, sessionId,
                        stopPosition, stopPosition, 0));
                }
            });
        return result.get();
    }

    @Override
    public long firstPosition(long recordingId) {
        if (recordingId != lastCut().recordingId()) lastCut();
        return firstPosition;
    }

    private long subscriptionPosition() {
        long position = 0;
        for (int i = 0; i < replaySubscription.imageCount(); i++) {
            Image image = replaySubscription.imageAtIndex(i);
            position = Math.max(position, image.position());
        }
        return position;
    }

    @Override
    public void close() {
        if (replaySubscription != null) replaySubscription.close();
        archive.close();
        aeron.close();
    }
}
