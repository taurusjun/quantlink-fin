import io.aeron.Aeron;
import io.aeron.archive.client.AeronArchive;
import io.aeron.archive.codecs.SourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Records the execution streams into Aeron Archive. This process is deliberately
 * separate from the control plane so a control-plane outage cannot create a
 * recording gap.
 */
public final class ArchiveRecorder {
    private ArchiveRecorder() {
    }

    public static void main(String[] args) throws Exception {
        String aeronDir = "";
        String control = "aeron:udp?endpoint=127.0.0.1:8010";
        int controlStream = 8010;
        String response = "aeron:udp?endpoint=127.0.0.1:8020";
        int responseStream = 8020;
        String events = "aeron:udp?endpoint=127.0.0.1:8011";
        int eventsStream = 8011;
        List<Integer> streams = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--control-channel" -> control = args[++i];
                case "--control-stream" -> controlStream = Integer.parseInt(args[++i]);
                case "--response-channel" -> response = args[++i];
                case "--response-stream" -> responseStream = Integer.parseInt(args[++i]);
                case "--events-channel" -> events = args[++i];
                case "--events-stream" -> eventsStream = Integer.parseInt(args[++i]);
                case "--stream" -> streams.add(Integer.parseInt(args[++i]));
                default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
            }
        }
        if (streams.isEmpty()) {
            streams = List.of(1001, 2001, 2002, 2003, 2004, 2006, 2007, 2008, 2009,
                2100, 2101, 2102, 2103, 2110, 2111, 2112, 2113,
                2120, 2121, 2122, 2123, 3120, 3121, 3122, 3123);
        }
        Aeron.Context aeronContext = new Aeron.Context();
        if (!aeronDir.isBlank()) aeronContext.aeronDirectoryName(aeronDir);
        try (Aeron aeron = Aeron.connect(aeronContext);
             AeronArchive archive = AeronArchive.connect(new AeronArchive.Context()
                 .aeron(aeron)
                 .controlRequestChannel(control)
                 .controlRequestStreamId(controlStream)
                 .controlResponseChannel(response)
                 .controlResponseStreamId(responseStream)
                 .recordingEventsChannel(events)
                 .recordingEventsStreamId(eventsStream))) {
            for (int stream : streams) {
                // A surviving recording may still be marked active while its
                // source publication vanished during a restart. Force one
                // re-arm on recorder startup so the live publication attaches.
                ensureRecording(archive, stream, true);
            }
            // Re-arm is deliberately startup-only. A periodic retry creates
            // empty recordings for streams with no live publisher. The agent
            // restarts this unit after a venue/adapter restart so the new
            // publication is captured from its current position.
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(1000);
            }
        }
    }

    /**
     * A recording stops when the source publication restarts. Re-arm it so
     * the next control-plane outage window is not silently unrecorded.
     */
    private static void ensureRecording(AeronArchive archive, int stream, boolean force) {
        boolean[] active = {false};
        archive.listRecordingsForUri(0, 200, "aeron:ipc", stream,
            (controlSessionId, correlationId, id, startTimestamp, stopTimestamp,
             startPosition, stopPosition, initialTermId, segmentFileLength,
             termBufferLength, mtuLength, sessionId, streamId, strippedChannel,
             originalChannel, sourceIdentity) -> {
                if (stopPosition == AeronArchive.NULL_POSITION
                    || stopTimestamp == AeronArchive.NULL_TIMESTAMP) {
                    active[0] = true;
                }
            });
        if (active[0] && !force) return;
        try {
            if (archive.tryStopRecording("aeron:ipc", stream)) {
                Thread.sleep(100);
            }
        } catch (Exception ignored) {
            // No active recording to stop.
        }
        try {
            long recordingId = archive.startRecording("aeron:ipc", stream, SourceLocation.LOCAL);
            System.out.println("[archive] stream=" + stream + " recordingId=" + recordingId);
        } catch (io.aeron.archive.client.ArchiveException ex) {
            System.err.println("[archive] stream=" + stream + " start failed: "
                + ex.getMessage());
        }
    }
}
