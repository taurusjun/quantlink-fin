package com.quantlink.fin.replay;

import com.quantlink.fin.aeron.AeronStreams;
import io.aeron.Aeron;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

// CLI output: intentionally uses stdout/stderr, not application logging.
public final class ReplayCli {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter INPUT_TIME =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss[.SSS]");

    private ReplayCli() {
    }

    public static void main(String[] args) throws Exception {
        Path file = null;
        Set<String> symbols = new LinkedHashSet<>();
        Set<String> prefixes = new LinkedHashSet<>();
        long limit = 0;
        int sample = 5;
        boolean publish = false;
        String channel = AeronStreams.CHANNEL;
        int stream = 1011;
        String aeronDir = "";
        String venueId = "REPLAY";
        String exchange = "SHFE";
        String engineId = "replay-engine";
        long replayEpoch = 1;
        String replaySession = "replay-session";
        long recordingId = 1;
        String environment = "REPLAY";
        double speed = 0;
        long startNanos = 0;
        long endNanos = 0;
        boolean rebaseTimestamps = false;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--file" -> file = Path.of(require(args, ++i, "--file"));
                case "--symbol" -> symbols.add(require(args, ++i, "--symbol"));
                case "--prefix" -> prefixes.add(require(args, ++i, "--prefix"));
                case "--limit" -> limit = Long.parseLong(require(args, ++i, "--limit"));
                case "--sample" -> sample = Integer.parseInt(require(args, ++i, "--sample"));
                case "--publish" -> publish = true;
                case "--channel" -> channel = require(args, ++i, "--channel");
                case "--stream" -> stream = Integer.parseInt(require(args, ++i, "--stream"));
                case "--aeron-dir" -> aeronDir = require(args, ++i, "--aeron-dir");
                case "--venue-id" -> venueId = require(args, ++i, "--venue-id");
                case "--exchange" -> exchange = require(args, ++i, "--exchange");
                case "--engine-id" -> engineId = require(args, ++i, "--engine-id");
                case "--replay-epoch" -> replayEpoch = Long.parseLong(require(args, ++i, "--replay-epoch"));
                case "--replay-session" -> replaySession = require(args, ++i, "--replay-session");
                case "--recording-id" -> recordingId = Long.parseLong(require(args, ++i, "--recording-id"));
                case "--environment" -> environment = require(args, ++i, "--environment");
                case "--speed" -> speed = Double.parseDouble(require(args, ++i, "--speed"));
                case "--start" -> startNanos = parseTime(require(args, ++i, "--start"));
                case "--end" -> endNanos = parseTime(require(args, ++i, "--end"));
                case "--rebase-timestamps" -> rebaseTimestamps = true;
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
        if (speed < 0) {
            throw new IllegalArgumentException("--speed must be >= 0");
        }
        if (publish && stream != 1011 && (stream < 9001 || stream > 9999)) {
            throw new IllegalArgumentException(
                "--publish requires --stream 1011 (test) or 9001-9999 (replay)");
        }
        if (startNanos > 0 && endNanos > 0 && startNanos > endNanos) {
            throw new IllegalArgumentException("--start must be <= --end");
        }

        if (!publish) {
            ReplayStats stats = run(file, symbols, prefixes, limit, startNanos, endNanos,
                speed, sample, ignored -> {
                });
            printSummary(stats, publish, channel, stream, speed);
            return;
        }

        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) {
            context.aeronDirectoryName(aeronDir);
        }
        final boolean rebase = rebaseTimestamps;
        try (Aeron aeron = Aeron.connect(context);
             ReplayAeronPublisher publisher = new ReplayAeronPublisher(aeron, channel, stream,
                 venueId, exchange, engineId, 1, 1, replayEpoch, replaySession,
                 recordingId, environment)) {
            // Without a connected image every offer returns NOT_CONNECTED and is
            // dropped, which turns a short replay into silence.
            if (!publisher.awaitSubscriber(5_000)) {
                System.err.println("[replay] no subscriber on stream " + stream
                    + "; ticks will be dropped");
            }
            ReplayStats stats = run(file, symbols, prefixes, limit, startNanos, endNanos,
                speed, sample, tick -> publisher.publish(tick,
                    rebase ? System.currentTimeMillis() * 1_000_000L
                        : tick.timestampNanos()));
            printSummary(stats, publish, channel, stream, speed);
        }
    }

    private static ReplayStats run(Path file, Set<String> symbols, Set<String> prefixes,
                                   long limit, long startNanos, long endNanos,
                                   double speed, int sample, Consumer<ReplayTick> sink)
        throws Exception {
        U50CsvReplayReader reader = new U50CsvReplayReader(file, symbols, prefixes,
            limit, startNanos, endNanos);
        AtomicLong printed = new AtomicLong();
        long[] firstTimestamp = {-1L};
        long wallStart = System.nanoTime();
        int sampleLimit = Math.max(0, sample);
        return reader.replay(tick -> {
            long eventTimestamp = tick.timestampNanos();
            if (firstTimestamp[0] < 0) {
                firstTimestamp[0] = eventTimestamp;
            }
            pace(eventTimestamp, firstTimestamp[0], wallStart, speed);
            sink.accept(tick);
            if (printed.getAndIncrement() < sampleLimit) {
                System.out.printf("%s option=%s bid1=%.2f ask1=%.2f last=%.2f ts=%d%n",
                    tick.instrumentId(), tick.option(), tick.bid1(), tick.ask1(),
                    tick.lastPrice(), eventTimestamp);
            }
        });
    }

    private static void pace(long eventTimestamp, long firstTimestamp,
                             long wallStart, double speed) {
        if (speed <= 0 || firstTimestamp <= 0 || eventTimestamp <= 0) {
            return;
        }
        long eventOffset = eventTimestamp - firstTimestamp;
        if (eventOffset <= 0) {
            return;
        }
        long target = wallStart + (long) (eventOffset / speed);
        long waitNanos = target - System.nanoTime();
        if (waitNanos > 0) {
            LockSupport.parkNanos(waitNanos);
        }
    }

    private static void printSummary(ReplayStats stats, boolean publish,
                                     String channel, int stream, double speed) {
        System.out.println(stats);
        System.out.println("symbols=" + stats.bySymbol().size());
        System.out.println("publish=" + publish + " channel=" + channel
            + " stream=" + stream + " speed=" + speed);
    }

    private static long parseTime(String value) {
        LocalDateTime dt;
        try {
            dt = LocalDateTime.parse(value, INPUT_TIME);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                "invalid time '" + value + "', expected yyyy-MM-dd HH:mm:ss[.SSS]", e);
        }
        return dt.atZone(SHANGHAI).toInstant().toEpochMilli() * 1_000_000L;
    }

    private static String require(String[] args, int index, String name) {
        if (index >= args.length) {
            throw new IllegalArgumentException(name + " requires a value");
        }
        return args[index];
    }

    private static void usage() {
        System.out.println("""
            Usage: ReplayCli --file <u50.csv> [options]
              --symbol <id>        exact instrument id (repeatable)
              --prefix <prefix>    instrument prefix, e.g. au2612 or ag2612 (repeatable)
              --start <time>       inclusive, yyyy-MM-dd HH:mm:ss[.SSS]
              --end <time>         inclusive, yyyy-MM-dd HH:mm:ss[.SSS]
              --limit N            max emitted ticks after filters
              --sample N           print first N ticks (default 5)
              --publish            publish SBE MarketData to Aeron
              --channel <channel>  default aeron:ipc
              --stream N           default 1011; publish requires 1011 or 9001-9999
              --venue-id <id>      venueId carried by replay envelopes (default REPLAY)
              --engine-id <id>     replay engine identity
              --replay-epoch N     replay epoch
              --replay-session S   replay session identity
              --recording-id N     Archive recording id
              --environment E      default REPLAY
              --aeron-dir <dir>    Aeron media driver directory
              --speed N            0 = as fast as possible, 1 = realtime, 10 = 10x
              --rebase-timestamps  publish with current wall-clock timestamps
            """);
    }
}
