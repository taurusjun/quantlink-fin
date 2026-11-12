import io.aeron.Aeron;
import io.aeron.archive.client.AeronArchive;
import io.aeron.archive.client.RecordingDescriptorConsumer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Lists archived recordings and replays one into a local Aeron channel.
 * The control-plane consumers are idempotent (orders by client_order_id,
 * trades by trade_id), so replaying into the same stream is safe and allows
 * a crash window to be replayed without inventing events.
 */
public final class ArchiveReplayTool {
    private static final class Recording {
        long id = -1;
        long startPosition;
        long stopPosition;
        boolean active;
    }

    private ArchiveReplayTool() {
    }

    private static Map<Integer, Long> checkpointPositions(String url, String user,
                                                          String password) {
        Map<Integer, Long> out = new HashMap<>();
        if (url == null || url.isBlank()) return out;
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).GET();
            if (!user.isBlank()) {
                String auth = Base64.getEncoder().encodeToString(
                    (user + ":" + password).getBytes(StandardCharsets.UTF_8));
                request.header("Authorization", "Basic " + auth);
            }
            String body = HttpClient.newHttpClient().send(request.build(),
                HttpResponse.BodyHandlers.ofString()).body();
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "\"stream_id\"\\s*:\\s*(\\d+).*?\"position\"\\s*:\\s*(\\d+)",
                java.util.regex.Pattern.DOTALL).matcher(body);
            while (matcher.find()) {
                out.put(Integer.parseInt(matcher.group(1)), Long.parseLong(matcher.group(2)));
            }
        } catch (Exception ex) {
            System.err.println("[replay] checkpoint fetch failed: " + ex.getMessage());
        }
        return out;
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
        int durationSeconds = 30;
        String checkpointUrl = "";
        String checkpointUser = "";
        String checkpointPassword = "";
        java.util.List<Integer> latestStreams = new java.util.ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--list" -> list = true;
                case "--latest-for-stream" -> latestStreams.add(Integer.parseInt(args[++i]));
                case "--duration-seconds" -> durationSeconds = Integer.parseInt(args[++i]);
                case "--checkpoint-url" -> checkpointUrl = args[++i];
                case "--checkpoint-user" -> checkpointUser = args[++i];
                case "--checkpoint-password" -> checkpointPassword = args[++i];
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
            if (!latestStreams.isEmpty()) {
                Map<Integer, Long> checkpoints = checkpointPositions(checkpointUrl,
                    checkpointUser, checkpointPassword);
                java.util.List<Long> replaySessions = new java.util.ArrayList<>();
                for (int stream : latestStreams) {
                    Recording latest = new Recording();
                    archive.listRecordingsForUri(0, 1000, "aeron:ipc", stream,
                        (controlSessionId, correlationId, id, startTimestamp, stopTimestamp,
                         startPosition, stopPosition, initialTermId, segmentFileLength,
                         termBufferLength, mtuLength, sessionId, streamId, strippedChannel,
                         originalChannel, sourceIdentity) -> {
                            boolean active = stopTimestamp == 0
                                || stopTimestamp == AeronArchive.NULL_TIMESTAMP
                                || stopPosition == AeronArchive.NULL_POSITION;
                            // A crashed/aborted recording can have a recording id
                            // but no fragments (limit == start). Do not select it:
                            // startReplay would reject 0..0 forever.
                            if (id > latest.id && (active || stopPosition > startPosition)) {
                                latest.id = id;
                                latest.startPosition = startPosition;
                                latest.stopPosition = stopPosition;
                                latest.active = active;
                            } else if (id > latest.id && !active) {
                                System.err.println("[replay] skipping empty recordingId=" + id
                                    + " stream=" + stream + " start=" + startPosition
                                    + " stop=" + stopPosition);
                            }
                        });
                    if (latest.id < 0) {
                        System.out.println("[replay] no usable recording for stream=" + stream);
                        continue;
                    }
                    if (!latest.active && latest.stopPosition <= latest.startPosition) {
                        System.err.println("[replay] skipping empty recordingId=" + latest.id
                            + " stream=" + stream + " start=" + latest.startPosition
                            + " stop=" + latest.stopPosition);
                        continue;
                    }
                    long checkpoint = checkpoints.getOrDefault(stream, AeronArchive.NULL_POSITION);
                    if (!latest.active && checkpoint >= latest.stopPosition) {
                        System.out.println("[replay] stream=" + stream + " already at checkpoint="
                            + checkpoint + " stop=" + latest.stopPosition + "; skipping");
                        continue;
                    }
                    long from = latest.startPosition;
                    long replayLength = latest.active
                        ? Long.MAX_VALUE : latest.stopPosition - latest.startPosition;
                    String coverage = "start";
                    if (checkpoint >= latest.startPosition
                        && (latest.active || checkpoint <= latest.stopPosition)) {
                        from = checkpoint;
                        coverage = "checkpoint";
                        if (!latest.active) {
                            replayLength = Math.max(1, latest.stopPosition - checkpoint);
                        }
                    } else if (checkpoint > latest.stopPosition && !latest.active) {
                        System.err.println("[replay] checkpoint beyond recording stream=" + stream
                            + " checkpoint=" + checkpoint + " recordingStop=" + latest.stopPosition
                            + "; skipping stale recording");
                        continue;
                    }
                    long sessionId;
                    try {
                        sessionId = archive.startReplay(latest.id, from, replayLength,
                            "aeron:ipc", stream);
                    } catch (RuntimeException ex) {
                        System.err.println("[replay] replay start rejected stream=" + stream
                            + " position=" + from + ": " + ex.getMessage()
                            + "; retrying from recording start");
                        from = latest.startPosition;
                        replayLength = latest.active
                            ? Long.MAX_VALUE : latest.stopPosition - latest.startPosition;
                        if (!latest.active && replayLength <= 0) {
                            System.err.println("[replay] empty recordingId=" + latest.id
                                + " stream=" + stream + "; skipping");
                            continue;
                        }
                        try {
                            sessionId = archive.startReplay(latest.id, from, replayLength,
                                "aeron:ipc", stream);
                        } catch (RuntimeException retry) {
                            System.err.println("[replay] replay retry rejected stream=" + stream
                                + ": " + retry.getMessage() + "; skipping");
                            continue;
                        }
                    }
                    replaySessions.add(sessionId);
                    System.out.println("[replay] recordingId=" + latest.id
                        + " stream=" + stream + " from=" + from + " (" + coverage + ")"
                        + " length=" + replayLength + " session=" + sessionId);
                }
                Thread.sleep(Math.max(1, durationSeconds) * 1000L);
                for (long session : replaySessions) {
                    archive.stopReplay(session);
                }
                return;
            }
            if (list || recordingId < 0) {
                archive.listRecordings(0, 1000, (controlSessionId, correlationId, id,
                    startTimestamp, stopTimestamp, startPosition, stopPosition, initialTermId,
                    segmentFileLength, termBufferLength, mtuLength, sessionId, streamId,
                    strippedChannel, originalChannel, sourceIdentity) -> {
                    System.out.println("recordingId=" + id + " stream=" + streamId
                        + " channel=" + originalChannel + " start=" + startPosition
                        + " stop=" + stopPosition + " stopTs=" + stopTimestamp
                        + " active=" + (stopTimestamp == 0));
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
