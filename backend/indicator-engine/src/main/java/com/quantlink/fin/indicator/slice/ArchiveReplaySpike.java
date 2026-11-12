package com.quantlink.fin.indicator.slice;

import io.aeron.Aeron;
import io.aeron.Subscription;
import io.aeron.archive.client.AeronArchive;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Real Aeron Archive replay spike.
 *
 * Example on the server that owns the Archive:
 *
 * java -Daeron.dir=/var/lib/quantlink-fin/aeron \
 *   -cp "...:aeron-archive-1.54.0.jar:..." \
 *   com.quantlink.fin.indicator.slice.ArchiveReplaySpike \
 *   --source-stream 1001 --replay-stream 9001 --duration-seconds 10
 */
public final class ArchiveReplaySpike {
    private static final class Recording {
        long id = -1;
        long startPosition;
        long stopPosition;
        long sessionId;
        boolean active;
    }

    public static void main(String[] args) throws Exception {
        String aeronDir = "";
        String control = "aeron:udp?endpoint=127.0.0.1:8010";
        int controlStream = 8010;
        String response = "aeron:udp?endpoint=127.0.0.1:8020";
        int responseStream = 8020;
        String events = "aeron:udp?endpoint=127.0.0.1:8011";
        int eventsStream = 8011;
        String replayChannel = "aeron:ipc";
        int sourceStream = 1001;
        int replayStream = 9001;
        long recordingId = -1;
        long from = -1;
        long to = -1;
        int durationSeconds = 10;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--control-channel" -> control = args[++i];
                case "--control-stream" -> controlStream = Integer.parseInt(args[++i]);
                case "--response-channel" -> response = args[++i];
                case "--response-stream" -> responseStream = Integer.parseInt(args[++i]);
                case "--events-channel" -> events = args[++i];
                case "--events-stream" -> eventsStream = Integer.parseInt(args[++i]);
                case "--source-stream" -> sourceStream = Integer.parseInt(args[++i]);
                case "--replay-channel" -> replayChannel = args[++i];
                case "--replay-stream" -> replayStream = Integer.parseInt(args[++i]);
                case "--recording-id" -> recordingId = Long.parseLong(args[++i]);
                case "--from" -> from = Long.parseLong(args[++i]);
                case "--to" -> to = Long.parseLong(args[++i]);
                case "--duration-seconds" -> durationSeconds = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        if (sourceStream == replayStream) {
            throw new IllegalArgumentException("replay stream must differ from source stream");
        }

        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        try (Aeron aeron = Aeron.connect(context);
             AeronArchive archive = AeronArchive.connect(new AeronArchive.Context()
                 .aeron(aeron)
                 .controlRequestChannel(control)
                 .controlRequestStreamId(controlStream)
                 .controlResponseChannel(response)
                 .controlResponseStreamId(responseStream)
                 .recordingEventsChannel(events)
                 .recordingEventsStreamId(eventsStream))) {

            Recording selected = new Recording();
            long requestedRecordingId = recordingId;
            archive.listRecordingsForUri(0, 100, "aeron:ipc", sourceStream,
                (controlSessionId, correlationId, id, startTimestamp, stopTimestamp,
                 startPosition, stopPosition, initialTermId, segmentFileLength,
                 termBufferLength, mtuLength, sessionId, streamId, strippedChannel,
                 originalChannel, sourceIdentity) -> {
                    if (requestedRecordingId >= 0 && id != requestedRecordingId) return;
                    if (id > selected.id) {
                        selected.id = id;
                        selected.startPosition = startPosition;
                        selected.stopPosition = stopPosition;
                        selected.sessionId = sessionId;
                        selected.active = stopTimestamp == 0
                            || stopTimestamp == AeronArchive.NULL_TIMESTAMP
                            || stopPosition == AeronArchive.NULL_POSITION;
                    }
                });
            if (selected.id < 0) {
                throw new IllegalStateException("no recording for stream " + sourceStream);
            }

            long start = from >= 0 ? from : selected.startPosition;
            long stop = to > start ? to
                : (selected.active ? start + 10_000_000 : selected.stopPosition);
            long length = Math.max(1, stop - start);

            Subscription replay = aeron.addSubscription(replayChannel, replayStream);
            long session = archive.startReplay(selected.id, start, length,
                replayChannel, replayStream);
            AtomicLong fragments = new AtomicLong();
            AtomicLong maxPosition = new AtomicLong();
            long deadline = System.nanoTime()
                + java.util.concurrent.TimeUnit.SECONDS.toNanos(Math.max(1, durationSeconds));
            try {
                while (System.nanoTime() < deadline) {
                    replay.poll((buffer, offset, len, header) -> {
                        fragments.incrementAndGet();
                        maxPosition.accumulateAndGet(header.position(), Math::max);
                    }, 10);
                }
            } finally {
                archive.stopReplay(session);
            }
            System.out.printf(
                "{\"recordingId\":%d,\"sourceStream\":%d,\"sessionId\":%d,"
                    + "\"active\":%s,\"from\":%d,\"to\":%d,\"fragments\":%d,"
                    + "\"maxPosition\":%d,\"replayStream\":%d}%n",
                selected.id, sourceStream, selected.sessionId, selected.active,
                start, stop, fragments.get(), maxPosition.get(), replayStream);
        }
    }
}
