import io.aeron.Aeron;
import io.aeron.archive.client.AeronArchive;

import java.util.ArrayList;
import java.util.List;

/**
 * Purges stopped Archive recordings older than a retention window. Active
 * recordings are always left alone. Dry-run is the default.
 */
public final class ArchiveRetentionTool {
    private record Recording(long id, long startTimestamp, long stopTimestamp, int streamId) {
    }

    private ArchiveRetentionTool() {
    }

    public static void main(String[] args) throws Exception {
        String control = "aeron:udp?endpoint=127.0.0.1:8010";
        int controlStream = 8010;
        String response = "aeron:udp?endpoint=127.0.0.1:8020";
        int responseStream = 8020;
        String events = "aeron:udp?endpoint=127.0.0.1:8011";
        int eventsStream = 8011;
        int retainDays = 30;
        boolean apply = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--control-channel" -> control = args[++i];
                case "--control-stream" -> controlStream = Integer.parseInt(args[++i]);
                case "--response-channel" -> response = args[++i];
                case "--response-stream" -> responseStream = Integer.parseInt(args[++i]);
                case "--events-channel" -> events = args[++i];
                case "--events-stream" -> eventsStream = Integer.parseInt(args[++i]);
                case "--retain-days" -> retainDays = Integer.parseInt(args[++i]);
                case "--apply" -> apply = true;
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        if (retainDays < 1) throw new IllegalArgumentException("retain-days must be >= 1");

        List<Recording> recordings = new ArrayList<>();
        try (Aeron aeron = Aeron.connect(new Aeron.Context());
             AeronArchive archive = AeronArchive.connect(new AeronArchive.Context()
                 .aeron(aeron)
                 .controlRequestChannel(control)
                 .controlRequestStreamId(controlStream)
                 .controlResponseChannel(response)
                 .controlResponseStreamId(responseStream)
                 .recordingEventsChannel(events)
                 .recordingEventsStreamId(eventsStream))) {
            archive.listRecordings(0, 10_000,
                (controlSessionId, correlationId, id, startTimestamp, stopTimestamp,
                 startPosition, stopPosition, initialTermId, segmentFileLength,
                 termBufferLength, mtuLength, sessionId, streamId, strippedChannel,
                 originalChannel, sourceIdentity) ->
                    recordings.add(new Recording(id, startTimestamp, stopTimestamp, streamId)));

            long cutoff = System.currentTimeMillis() - retainDays * 86_400_000L;
            int purged = 0;
            for (Recording recording : recordings) {
                if (recording.stopTimestamp <= 0) continue;
                if (recording.stopTimestamp > cutoff) continue;
                if (apply) {
                    try {
                        archive.purgeRecording(recording.id);
                        purged++;
                    } catch (RuntimeException ex) {
                        System.err.println("[retention] purge failed id=" + recording.id
                            + ": " + ex.getMessage());
                    }
                } else {
                    purged++;
                }
                System.out.println("[retention] " + (apply ? "purged" : "would purge")
                    + " id=" + recording.id + " stream=" + recording.streamId
                    + " stopped=" + recording.stopTimestamp);
            }
            System.out.println("[retention] mode=" + (apply ? "apply" : "dry-run")
                + " retainDays=" + retainDays + " candidates=" + purged
                + " total=" + recordings.size());
        }
    }
}
