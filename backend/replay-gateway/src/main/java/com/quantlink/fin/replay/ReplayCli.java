package com.quantlink.fin.replay;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

// CLI output: intentionally uses stdout/stderr, not application logging.
public final class ReplayCli {
    private ReplayCli() {
    }

    public static void main(String[] args) throws Exception {
        Path file = null;
        Set<String> symbols = new LinkedHashSet<>();
        long limit = 0;
        int sample = 5;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--file" -> file = Path.of(require(args, ++i, "--file"));
                case "--symbol" -> symbols.add(require(args, ++i, "--symbol"));
                case "--limit" -> limit = Long.parseLong(require(args, ++i, "--limit"));
                case "--sample" -> sample = Integer.parseInt(require(args, ++i, "--sample"));
                case "--help", "-h" -> {
                    usage();
                    return;
                }
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        if (file == null) {
            usage();
            System.exit(2);
        }

        U50CsvReplayReader reader = new U50CsvReplayReader(file, symbols, limit);
        AtomicLong printed = new AtomicLong();
        int sampleLimit = sample;
        ReplayStats stats = reader.replay(tick -> {
            if (printed.getAndIncrement() < sampleLimit) {
                System.out.printf("%s option=%s bid1=%.2f ask1=%.2f last=%.2f ts=%d%n",
                    tick.instrumentId(), tick.option(), tick.bid1(), tick.ask1(),
                    tick.lastPrice(), tick.timestampNanos());
            }
        });
        System.out.println(stats);
        System.out.println("symbols=" + stats.bySymbol());
    }

    private static String require(String[] args, int index, String name) {
        if (index >= args.length) {
            throw new IllegalArgumentException(name + " requires a value");
        }
        return args[index];
    }

    private static void usage() {
        System.out.println("""
            Usage: ReplayCli --file <u50.csv> [--symbol <id>]... [--limit N] [--sample N]
            """);
    }
}
