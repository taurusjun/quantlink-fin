import io.aeron.Aeron;
import io.aeron.archive.client.AeronArchive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Purges stopped Archive recordings older than a retention window. Active
 * recordings are always left alone. Dry-run is the default.
 */
public final class ArchiveRetentionTool {
    private record Recording(long id, long startTimestamp, long stopTimestamp, int streamId) {
    }

    private ArchiveRetentionTool() {
    }

    private static Set<Long> readProtectedIds(String path) throws IOException {
        Set<Long> ids = new HashSet<>();
        if (path == null || path.isBlank()) return ids;
        for (String line : Files.readAllLines(Path.of(path))) {
            String value = line.strip();
            if (value.isEmpty() || value.startsWith("#")) continue;
            ids.add(Long.parseLong(value));
        }
        return ids;
    }

    public static void main(String[] args) throws Exception {
        String control = "aeron:udp?endpoint=127.0.0.1:8010";
        int controlStream = 8010;
        String response = "aeron:udp?endpoint=127.0.0.1:8020";
        int responseStream = 8020;
        String events = "aeron:udp?endpoint=127.0.0.1:8011";
        int eventsStream = 8011;
        int retainDays = 30;
        int onlyStream = -1;
        int maxActiveHours = 24;
        String protectedFile = "";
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
                case "--stream" -> onlyStream = Integer.parseInt(args[++i]);
                case "--max-active-hours" -> maxActiveHours = Integer.parseInt(args[++i]);
                case "--protected-file" -> protectedFile = args[++i];
                case "--apply" -> apply = true;
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        if (retainDays < 1) throw new IllegalArgumentException("retain-days must be >= 1");
        if (maxActiveHours < 1) throw new IllegalArgumentException("max-active-hours must be >= 1");
        if (apply && protectedFile.isBlank()) {
            throw new IllegalArgumentException(
                "--apply requires --protected-file exported from indicator_archive_ref");
        }
        Set<Long> protectedIds = readProtectedIds(protectedFile);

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
            long now = System.currentTimeMillis();
            int purged = 0;
            int activeWarnings = 0;
            for (Recording recording : recordings) {
                if (onlyStream > 0 && recording.streamId != onlyStream) continue;
                if (recording.stopTimestamp <= 0) {
                    long activeHours = Math.max(0,
                        (now - recording.startTimestamp) / 3_600_000L);
                    if (activeHours >= maxActiveHours) {
                        activeWarnings++;
                        System.err.println("[retention] active recording too old id="
                            + recording.id + " stream=" + recording.streamId
                            + " ageHours=" + activeHours);
                    }
                    continue;
                }
                if (recording.stopTimestamp > cutoff) continue;
                if (protectedIds.contains(recording.id)) {
                    System.err.println("[retention] protected recording id=" + recording.id
                        + " stream=" + recording.streamId + "; skipping");
                    continue;
                }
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
                + " retainDays=" + retainDays + " stream=" + onlyStream
                + " protected=" + protectedIds.size()
                + " candidates=" + purged + " activeWarnings=" + activeWarnings
                + " total=" + recordings.size());
        }
    }
}
