package com.quantlink.fin.indicator.slice;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32C;

/**
 * Segmented applyCut journal (AQJ1) per ADR-003.
 *
 * <p>Records are append-only, CRC32C protected and fsynced. Recovery scans by
 * (segmentId, offset), truncates one torn tail, and fails closed on corruption
 * in the middle of a segment.</p>
 */
public final class SegmentedApplyCutJournal implements ApplyCutSink, AutoCloseable {
    public enum RecordType { PREPARED, APPLIED, ABORTED }

    public record Entry(RecordType type, long segmentId, long offset, int length,
                        String applyId, String cutId, String indicatorId, String payload) {
        public long endOffset() {
            return offset + length;
        }
    }

    public record Recovery(List<Entry> entries, long durableSegmentId, long durableOffset,
                           int truncatedBytes, String lastApplyId) {
        public Optional<Entry> latest(String applyId) {
            return entries.stream()
                .filter(e -> e.applyId().equals(applyId))
                .max(Comparator.comparingLong(Entry::segmentId).thenComparingLong(Entry::offset));
        }

        public long safeCheckpointOffset() {
            long safe = 0;
            for (Entry entry : entries) {
                if (entry.type() != RecordType.PREPARED) safe = entry.endOffset();
            }
            return safe;
        }
    }

    private static final byte[] MAGIC = {'A', 'Q', 'J', '1'};
    private static final int VERSION = 1;
    private static final int HEADER = 12;
    private static final int CRC = 4;
    private static final int MAX_PAYLOAD = 64 * 1024;
    private static final Pattern APPLY_ID = Pattern.compile("\"applyId\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern CUT_ID = Pattern.compile("\"cutId\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern INDICATOR_ID =
        Pattern.compile("\"indicatorId\"\\s*:\\s*\"([^\"]*)\"");

    private final Path directory;
    private long segmentId;
    private FileChannel channel;
    private long offset;

    public SegmentedApplyCutJournal(Path directory, long maxSegmentBytes) throws IOException {
        if (maxSegmentBytes < HEADER + CRC + 32) {
            throw new IllegalArgumentException("maxSegmentBytes too small");
        }
        this.directory = directory;
        Files.createDirectories(directory);
        this.maxSegmentBytes = maxSegmentBytes;
        Recovery recovery = scan();
        segmentId = recovery.entries().isEmpty() ? 1 : Math.max(1, recovery.durableSegmentId());
        channel = openSegment(segmentId);
        offset = channel.size();
    }

    private final long maxSegmentBytes;

    @Override
    public synchronized void write(ApplyCut cut) throws IOException {
        appendPrepared(cut.applyId(), Long.toString(cut.cut().recordingId()),
            cut.indicatorId(), "{\"streamId\":" + cut.cut().streamId()
                + ",\"position\":" + cut.cut().position()
                + ",\"nextPosition\":" + cut.cut().nextPosition()
                + ",\"capturedAt\":" + cut.capturedAtMillis() + "}");
    }

    public synchronized Entry appendPrepared(String applyId, String cutId, String indicatorId,
                                             String payload) throws IOException {
        return append(RecordType.PREPARED, applyId, cutId, indicatorId, payload);
    }

    public synchronized Entry appendApplied(String applyId, String cutId, String indicatorId,
                                            String payload) throws IOException {
        return append(RecordType.APPLIED, applyId, cutId, indicatorId, payload);
    }

    public synchronized Entry appendAborted(String applyId, String cutId, String indicatorId,
                                            String payload) throws IOException {
        return append(RecordType.ABORTED, applyId, cutId, indicatorId, payload);
    }

    private Entry append(RecordType type, String applyId, String cutId, String indicatorId,
                         String payload) throws IOException {
        String json = payloadJson(applyId, cutId, indicatorId, payload == null ? "" : payload);
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        if (body.length > MAX_PAYLOAD) throw new IllegalArgumentException("payload too large");
        int length = HEADER + body.length + CRC;
        if (offset > 0 && offset + length > maxSegmentBytes) {
            channel.close();
            segmentId++;
            channel = openSegment(segmentId);
            offset = 0;
        }
        long at = offset;
        ByteBuffer buffer = ByteBuffer.allocate(length);
        buffer.put(MAGIC).putShort((short) VERSION).put((byte) type.ordinal()).put((byte) 0)
            .putInt(body.length).put(body);
        CRC32C crc = new CRC32C();
        crc.update(buffer.array(), 0, HEADER + body.length);
        buffer.putInt((int) crc.getValue());
        buffer.flip();
        while (buffer.hasRemaining()) channel.write(buffer);
        channel.force(true);
        offset += length;
        return new Entry(type, segmentId, at, length, applyId, cutId, indicatorId, json);
    }

    public synchronized Recovery scan() throws IOException {
        List<Path> files;
        try (var stream = Files.list(directory)) {
            files = stream.filter(p -> p.getFileName().toString().matches("applycut-\\d{6}\\.aqj"))
                .sorted().toList();
        }
        List<Entry> entries = new ArrayList<>();
        long durableSegment = 0;
        long durableOffset = 0;
        int truncated = 0;
        for (Path file : files) {
            long seg = Long.parseLong(file.getFileName().toString()
                .substring("applycut-".length(), "applycut-".length() + 6));
            byte[] bytes = Files.readAllBytes(file);
            int pos = 0;
            while (pos < bytes.length) {
                if (bytes.length - pos < HEADER) {
                    truncated += bytes.length - pos;
                    truncate(file, pos);
                    break;
                }
                if (!matchesMagic(bytes, pos)) {
                    throw new IOException("bad AQJ1 magic at segment " + seg + " offset " + pos);
                }
                int version = ((bytes[pos + 4] & 0xff) << 8) | (bytes[pos + 5] & 0xff);
                if (version != VERSION) {
                    throw new IOException("unsupported AQJ version " + version);
                }
                int type = bytes[pos + 6] & 0xff;
                int payloadLength = ByteBuffer.wrap(bytes, pos + 8, 4).getInt();
                if (payloadLength < 0 || payloadLength > MAX_PAYLOAD) {
                    throw new IOException("bad payload length at segment " + seg + " offset " + pos);
                }
                int total = HEADER + payloadLength + CRC;
                if (pos + total > bytes.length) {
                    truncated += bytes.length - pos;
                    truncate(file, pos);
                    break;
                }
                CRC32C crc = new CRC32C();
                crc.update(bytes, pos, HEADER + payloadLength);
                int expected = ByteBuffer.wrap(bytes, pos + HEADER + payloadLength, CRC).getInt();
                if ((int) crc.getValue() != expected) {
                    throw new IOException("CRC mismatch at segment " + seg + " offset " + pos);
                }
                String payload = new String(bytes, pos + HEADER, payloadLength,
                    StandardCharsets.UTF_8);
                entries.add(new Entry(recordType(type), seg, pos, total,
                    extract(APPLY_ID, payload), extract(CUT_ID, payload),
                    extract(INDICATOR_ID, payload), payload));
                pos += total;
            }
            durableSegment = seg;
            durableOffset = pos;
        }
        String lastApply = entries.isEmpty() ? "" : entries.get(entries.size() - 1).applyId();
        return new Recovery(List.copyOf(entries), durableSegment, durableOffset, truncated, lastApply);
    }

    public synchronized Optional<Entry> latest(String applyId) throws IOException {
        return scan().latest(applyId);
    }

    private static RecordType recordType(int value) throws IOException {
        return switch (value) {
            case 0 -> RecordType.PREPARED;
            case 1 -> RecordType.APPLIED;
            case 2 -> RecordType.ABORTED;
            default -> throw new IOException("unknown record type " + value);
        };
    }

    private static boolean matchesMagic(byte[] bytes, int offset) {
        for (int i = 0; i < MAGIC.length; i++) if (bytes[offset + i] != MAGIC[i]) return false;
        return true;
    }

    private static String extract(Pattern pattern, String payload) {
        Matcher m = pattern.matcher(payload);
        return m.find() ? m.group(1) : "";
    }

    private static String payloadJson(String applyId, String cutId, String indicatorId,
                                      String payload) {
        return "{\"applyId\":\"" + escape(applyId) + "\",\"cutId\":\"" + escape(cutId)
            + "\",\"indicatorId\":\"" + escape(indicatorId) + "\",\"payload\":\""
            + escape(payload) + "\"}";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void truncate(Path file, int length) throws IOException {
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.WRITE)) {
            ch.truncate(length);
            ch.force(true);
        }
    }

    private FileChannel openSegment(long id) throws IOException {
        return FileChannel.open(directory.resolve(String.format("applycut-%06d.aqj", id)),
            StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    @Override
    public synchronized void close() throws IOException {
        if (channel != null) channel.close();
    }
}
