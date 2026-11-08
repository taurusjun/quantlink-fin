import io.aeron.Aeron;
import io.aeron.archive.client.AeronArchive;
import io.aeron.archive.client.RecordingDescriptorConsumer;

/**
 * Lists archived recordings and replays one into a local Aeron channel.
 * The control-plane consumers are idempotent (orders by client_order_id,
 * trades by trade_id), so replaying into the same stream is safe and allows
 * a crash window to be replayed without inventing events.
 */
public final class ArchiveReplayTool {
    private ArchiveReplayTool() {
    }

    public static void main(String[] args) throws Exception {
        String control = "aeron:udp?endpoint=127.0.0.1:8010";
        int controlStream = 8010;
        String response = "aeron:udp?endpoint=127.0.0.1:8020";
        int responseStream = 8020;
        String events = "aeron:udp?endpoint=127.0.0.1:8011";
        int eventsStream = 8011;
        long recordingId = -1;
        long position = AeronArchive.NULL_POSITION;
        long length = AeronArchive.REPLAY_ALL_AND_STOP;
        String replayChannel = "aeron:ipc";
        int replayStream = 0;
        boolean list = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--list" -> list = true;
                case "--recording-id" -> recordingId = Long.parseLong(args[++i]);
                case "--position" -> position = Long.parseLong(args[++i]);
                case "--length" -> length = Long.parseLong(args[++i]);
                case "--replay-channel" -> replayChannel = args[++i];
                case "--replay-stream" -> replayStream = Integer.parseInt(args[++i]);
                case "--control-channel" -> control = args[++i];
                case "--control-stream" -> controlStream = Integer.parseInt(args[++i]);
                case "--response-channel" -> response = args[++i];
                case "--response-stream" -> responseStream = Integer.parseInt(args[++i]);
                case "--events-channel" -> events = args[++i];
                case "--events-stream" -> eventsStream = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        Aeron.Context context = new Aeron.Context();
        try (Aeron aeron = Aeron.connect(context);
             AeronArchive archive = AeronArchive.connect(new AeronArchive.Context()
                 .aeron(aeron)
                 .controlRequestChannel(control)
                 .controlRequestStreamId(controlStream)
                 .controlResponseChannel(response)
                 .controlResponseStreamId(responseStream)
                 .recordingEventsChannel(events)
                 .recordingEventsStreamId(eventsStream))) {
            if (list || recordingId < 0) {
                archive.listRecordings(0, 1000, (controlSessionId, correlationId, id,
                    startTimestamp, stopTimestamp, startPosition, stopPosition, initialTermId,
                    segmentFileLength, termBufferLength, mtuLength, sessionId, streamId,
                    strippedChannel, originalChannel, sourceIdentity) -> {
                    System.out.println("recordingId=" + id + " stream=" + streamId
                        + " channel=" + originalChannel + " start=" + startPosition
                        + " stop=" + stopPosition + " active=" + (stopTimestamp == 0));
                });
                return;
            }
            if (replayStream <= 0) {
                throw new IllegalArgumentException("--replay-stream is required");
            }
            long sessionId = archive.startReplay(recordingId, position, length,
                replayChannel, replayStream);
            System.out.println("replaySessionId=" + sessionId + " recordingId=" + recordingId
                + " channel=" + replayChannel + " stream=" + replayStream);
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(1000);
            }
        }
    }
}
