package com.quantlink.fin.indicator.slice;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

/**
 * File-backed applyCut journal. One small text file per applyId, written with
 * temp file + fsync + atomic rename. This is deliberately simple; production
 * can replace it with a segmented WAL without changing the ApplyCut contract.
 */
public final class FileApplyCutJournal implements ApplyCutSink, AutoCloseable {
    private static final boolean WINDOWS =
        System.getProperty("os.name", "").startsWith("Windows");

    private final Path directory;

    public FileApplyCutJournal(Path directory) throws IOException {
        this.directory = directory;
        Files.createDirectories(directory);
    }

    public void write(ApplyCut cut) throws IOException {
        String text = String.join("\n",
            cut.applyId(),
            cut.indicatorId(),
            Long.toString(cut.cut().recordingId()),
            Integer.toString(cut.cut().streamId()),
            Integer.toString(cut.cut().sessionId()),
            Long.toString(cut.cut().position()),
            Long.toString(cut.cut().nextPosition()),
            Long.toString(cut.cut().eventTimeMillis()),
            Long.toString(cut.capturedAtMillis())) + "\n";
        Path target = directory.resolve(cut.applyId() + ".applycut");
        Path tmp = directory.resolve(cut.applyId() + ".applycut.tmp");
        try (FileChannel channel = FileChannel.open(tmp,
            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            channel.write(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        }
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        if (!WINDOWS) {
            // POSIX: the rename is durable only once the directory entry is synced.
            // Windows cannot open a directory as a channel (AccessDeniedException);
            // there MoveFileEx with ATOMIC_MOVE is the commit point.
            try (FileChannel dir = FileChannel.open(directory, StandardOpenOption.READ)) {
                dir.force(true);
            }
        }
    }

    public Optional<ApplyCut> latest() throws IOException {
        Path latest = null;
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                if (!file.getFileName().toString().endsWith(".applycut")) continue;
                if (latest == null || Files.getLastModifiedTime(file)
                    .compareTo(Files.getLastModifiedTime(latest)) > 0) {
                    latest = file;
                }
            }
        }
        if (latest == null) return Optional.empty();
        String name = latest.getFileName().toString();
        return read(name.substring(0, name.length() - ".applycut".length()));
    }

    public Optional<ApplyCut> read(String applyId) throws IOException {
        Path file = directory.resolve(applyId + ".applycut");
        if (!Files.isRegularFile(file)) return Optional.empty();
        String[] lines = Files.readString(file).trim().split("\n");
        if (lines.length != 9) throw new IOException("corrupt applyCut: " + file);
        StreamCut cut = new StreamCut(
            Long.parseLong(lines[2]), Integer.parseInt(lines[3]), Integer.parseInt(lines[4]),
            Long.parseLong(lines[5]), Long.parseLong(lines[6]), Long.parseLong(lines[7]));
        return Optional.of(new ApplyCut(lines[0], lines[1], cut, Long.parseLong(lines[8])));
    }

    @Override
    public void close() {
        // nothing to close; retained for API symmetry
    }
}
