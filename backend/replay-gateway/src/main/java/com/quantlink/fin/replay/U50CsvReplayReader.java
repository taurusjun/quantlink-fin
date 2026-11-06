package com.quantlink.fin.replay;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.function.Consumer;

public final class U50CsvReplayReader {
    private final Path file;
    private final Set<String> symbols;
    private final long limit;

    public U50CsvReplayReader(Path file, Set<String> symbols, long limit) {
        this.file = file;
        this.symbols = symbols;
        this.limit = limit;
    }

    public ReplayStats replay(Consumer<ReplayTick> sink) throws IOException {
        ReplayStats stats = new ReplayStats();
        long emitted = 0;
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            long lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                String[] cols = line.split(",", -1);
                if (U50CsvParser.isHeader(cols)) {
                    continue;
                }
                if (cols.length < U50CsvParser.COLUMNS) {
                    stats.markMalformed();
                    continue;
                }
                ReplayTick tick;
                try {
                    tick = U50CsvParser.parse(line);
                } catch (RuntimeException e) {
                    stats.markMalformed();
                    continue;
                }
                if (!symbols.isEmpty() && !symbols.contains(tick.instrumentId())) {
                    stats.markFiltered();
                    continue;
                }
                stats.accept(tick);
                sink.accept(tick);
                emitted++;
                if (limit > 0 && emitted >= limit) {
                    break;
                }
            }
        }
        return stats;
    }
}
