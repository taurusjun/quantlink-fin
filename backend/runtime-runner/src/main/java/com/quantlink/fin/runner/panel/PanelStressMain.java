package com.quantlink.fin.runner.panel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.sun.net.httpserver.HttpServer;

import java.io.BufferedReader;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

/**
 * Capacity check of the option panel on historical quotes: every chain of
 * every product exported for a day, through one engine, with the live
 * process's thread layout.
 *
 * <p>Historical data only, never connected to a live panel. The input is a
 * directory per trading day, each holding one {@code export_panel_replay.py}
 * export per chain ({@code <root>/<yyyymmdd>/<chain>.csv}). Every day but the
 * last is replayed as fast as possible on one thread, so the centres' spread
 * histories and band windows are as full as they are on a running panel. The
 * last day is then replayed on a clock running {@code --speed} times market
 * time, by three threads as in {@link OptionPanelMain}:</p>
 * <ul>
 *   <li>the feed applies every quote when the clock reaches its time stamp;</li>
 *   <li>the publisher takes a snapshot, serialises every chain and posts it to
 *       a local stand-in of the control plane, then waits one publish interval;</li>
 *   <li>the centre thread runs the centre at every minute boundary.</li>
 * </ul>
 * <p>At speed {@code k} every thread has {@code 1/k} of the live time per unit
 * of work, so the highest speed at which nothing falls behind is the panel's
 * headroom over a live day on this machine. A gap of more than five minutes
 * with no quote of any chain (a session break) is skipped.</p>
 *
 * <pre>
 *   ./gradlew :backend:runtime-runner:panelStress --args="build/stress 20261103,20261104,20261105 --speed 10"
 * </pre>
 * Options: {@code --speed k} (default 1), {@code --from yyyy-MM-ddTHH:mm} and
 * {@code --minutes n} to pace only part of the last day (the rest before
 * {@code --from} is replayed unpaced), {@code --publish-ms}, {@code --fit-ms},
 * {@code --no-http}, {@code --report file.json}.
 */
public final class PanelStressMain {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long MINUTE_MS = OptionPanelEngine.CENTER_FRAME_MS;
    /** No quote of any chain for this long is a session break, not a quiet market. */
    private static final long SKIP_GAP_MS = 5 * 60_000L;

    private PanelStressMain() {
    }

    record Options(Path root, List<String> days, double speed, LocalDateTime from, int minutes,
                   long publishMs, long fitMs, boolean http, Path report) {
    }

    public static void main(String[] args) throws Exception {
        Options options = parse(args);
        Map<String, Object> report = run(options);
        if (options.report() != null) {
            JSON.writerWithDefaultPrettyPrinter().writeValue(options.report().toFile(), report);
            System.out.println("[stress] report -> " + options.report());
        }
    }

    static Options parse(String[] args) {
        if (args.length < 2) {
            throw new IllegalArgumentException("usage: PanelStressMain <root> <day,day,...> [--speed k] "
                + "[--from yyyy-MM-ddTHH:mm] [--minutes n] [--publish-ms ms] [--fit-ms ms] [--no-http] "
                + "[--report file]");
        }
        double speed = 1;
        LocalDateTime from = null;
        int minutes = 0;
        long publishMs = 1_000;
        long fitMs = 3_000;
        boolean http = true;
        Path report = null;
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--speed" -> speed = Double.parseDouble(args[++i]);
                case "--from" -> from = LocalDateTime.parse(args[++i]);
                case "--minutes" -> minutes = Integer.parseInt(args[++i]);
                case "--publish-ms" -> publishMs = Long.parseLong(args[++i]);
                case "--fit-ms" -> fitMs = Long.parseLong(args[++i]);
                case "--no-http" -> http = false;
                case "--report" -> report = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        if (!(speed > 0)) throw new IllegalArgumentException("--speed must be positive");
        return new Options(Path.of(args[0]), List.of(args[1].split(",")), speed, from, minutes,
            publishMs, fitMs, http, report);
    }

    /** One chain's exports, oldest day first, and the facts of its last day. */
    record ChainSource(String chainId, ReplayExport meta, List<Path> files) {
    }

    static List<ChainSource> sources(Options options) throws IOException {
        String last = options.days().get(options.days().size() - 1);
        List<Path> lastDay;
        try (Stream<Path> files = Files.list(options.root().resolve(last))) {
            lastDay = files.filter(path -> path.getFileName().toString().endsWith(".csv")).sorted().toList();
        }
        List<ChainSource> out = new ArrayList<>();
        for (Path csv : lastDay) {
            String name = csv.getFileName().toString();
            List<Path> files = new ArrayList<>();
            for (String day : options.days()) {
                Path file = options.root().resolve(day).resolve(name);
                if (Files.isRegularFile(file)) files.add(file);
            }
            out.add(new ChainSource(name.substring(0, name.length() - ".csv".length()),
                ReplayExport.readMeta(csv), files));
        }
        return out;
    }

    static Map<String, Object> run(Options options) throws Exception {
        List<ChainSource> sources = sources(options);
        if (sources.isEmpty()) throw new IllegalArgumentException("no export under " + options.root());
        Set<LocalDate> calendar = new TreeSet<>();
        List<OptionPanelEngine.ChainSpec> specs = new ArrayList<>();
        for (ChainSource source : sources) {
            for (Path file : source.files()) calendar.addAll(ReplayExport.readMeta(file).calendar());
            ReplayExport meta = source.meta();
            specs.add(new OptionPanelEngine.ChainSpec(meta.chainId(), terms(source.files()), meta.expiry(),
                meta.phases(), 5_000, meta.optionTick()));
        }
        Path centres = Files.createTempDirectory("qf-panel-stress-centres");
        PriorityQueue<Cursor> queue = new PriorityQueue<>(Comparator.comparingLong(Cursor::ts));
        for (ChainSource source : sources) {
            Cursor cursor = new Cursor(source.meta().chainId(), source.files());
            if (cursor.advance()) queue.add(cursor);
        }
        long start = queue.isEmpty() ? 0 : queue.peek().ts();
        OptionPanelEngine engine = new OptionPanelEngine(specs, 0.0, calendar, start, options.fitMs(),
            new CenterStore.JsonFiles(centres));
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, start);

        int lastDay = Integer.parseInt(options.days().get(options.days().size() - 1));
        long pacedFrom = options.from() == null ? Long.MIN_VALUE
            : options.from().atZone(ZONE).toInstant().toEpochMilli();
        System.out.println("[stress] " + specs.size() + " chains, days " + options.days()
            + ", speed " + options.speed() + "x");

        // warm-up: earlier days (and the last day up to --from) as fast as possible
        long warmWall = System.nanoTime();
        long warmQuotes = 0;
        long nextBoundary = Long.MIN_VALUE;
        while (!queue.isEmpty()) {
            Cursor cursor = queue.peek();
            if (cursor.tradingDay() >= lastDay && cursor.ts() >= pacedFrom) break;
            queue.poll();
            long ts = cursor.ts();
            if (nextBoundary == Long.MIN_VALUE) nextBoundary = Math.floorDiv(ts + MINUTE_MS - 1, MINUTE_MS) * MINUTE_MS;
            while (nextBoundary < ts) {
                engine.runCenter(nextBoundary);
                nextBoundary += MINUTE_MS;
            }
            warmQuotes += cursor.apply(engine, null);
            if (ts == nextBoundary) {
                engine.runCenter(nextBoundary);
                nextBoundary += MINUTE_MS;
            }
            if (cursor.advance()) queue.add(cursor);
        }
        double warmSeconds = (System.nanoTime() - warmWall) / 1e9;
        System.out.printf("[stress] warm-up: %d quotes in %.1f s%n", warmQuotes, warmSeconds);
        if (queue.isEmpty()) throw new IllegalStateException("no quote of the last day to pace");

        Paced paced = paced(engine, queue, options);

        Map<String, Integer> statuses = new TreeMap<>();
        for (Map<String, Object> chain : engine.snapshot(paced.endVirtual())) {
            Object center = chain.get("center");
            String status = center instanceof Map<?, ?> map ? String.valueOf(map.get("status")) : "NONE";
            statuses.merge(status, 1, Integer::sum);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("chains", specs.size());
        report.put("centreStatus", statuses);
        report.put("days", options.days());
        report.put("speed", options.speed());
        report.put("publishMs", options.publishMs());
        report.put("fitMs", options.fitMs());
        report.put("http", options.http());
        report.put("cpus", Runtime.getRuntime().availableProcessors());
        report.put("warmQuotes", warmQuotes);
        report.put("warmSeconds", round(warmSeconds));
        report.putAll(paced.report());
        print(report);
        return report;
    }

    /** Every option the files quote, as the chain's terms. */
    private static Map<String, OptionPanelModel.Terms> terms(List<Path> files) throws IOException {
        Map<String, OptionPanelModel.Terms> terms = new LinkedHashMap<>();
        Map<String, String> codes = new HashMap<>();
        for (Path file : files) {
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line = reader.readLine();
                while ((line = reader.readLine()) != null) {
                    ReplayExport.Row row = ReplayExport.parse(line, codes);
                    if (row != null) {
                        terms.putIfAbsent(row.code(), new OptionPanelModel.Terms(row.code(), row.call(), row.strike()));
                    }
                }
            }
        }
        return terms;
    }

    private record Paced(long endVirtual, Map<String, Object> report) {
    }

    private static Paced paced(OptionPanelEngine engine, PriorityQueue<Cursor> queue, Options options)
            throws Exception {
        long first = queue.peek().ts();
        long end = options.minutes() > 0 ? first + options.minutes() * MINUTE_MS : Long.MAX_VALUE;
        VirtualClock clock = new VirtualClock(first, options.speed());
        AtomicBoolean done = new AtomicBoolean();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();

        Samples quoteNs = new Samples();
        Samples feedLagMs = new Samples();
        Samples snapshotNs = new Samples();
        Samples publishNs = new Samples();
        Samples centreNs = new Samples();
        Samples centreStartLagMs = new Samples();
        AtomicLong missedMinutes = new AtomicLong();
        AtomicLong sessionBreaks = new AtomicLong();
        AtomicLong publishedBytes = new AtomicLong();
        AtomicLong publishFailures = new AtomicLong();
        Map<String, Long> cpuNs = new LinkedHashMap<>();

        HttpServer server = null;
        ExecutorService serverThreads = null;
        HttpClient client = null;
        URI uri = null;
        if (options.http()) {
            // a stand-in of the control plane: the live publisher posts every chain, one after the other
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/api/v1/option-panel/state", exchange -> {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            serverThreads = Executors.newFixedThreadPool(2);
            server.setExecutor(serverThreads);
            server.start();
            client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/option-panel/state");
        }
        HttpClient http = client;
        URI target = uri;

        Thread publisher = Thread.ofPlatform().name("stress-publish").unstarted(() -> {
            while (!done.get()) {
                long now = clock.now();
                long t0 = System.nanoTime();
                List<Map<String, Object>> snapshot = engine.snapshot(now);
                long t1 = System.nanoTime();
                for (Map<String, Object> chain : snapshot) {
                    Map<String, Object> body = new LinkedHashMap<>(chain);
                    body.put("type", "option_panel");
                    body.put("computedBy", "runtime");
                    try {
                        String json = JSON.writeValueAsString(body);
                        publishedBytes.addAndGet(json.length());
                        if (http != null) {
                            http.send(HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(5))
                                    .header("Content-Type", "application/json")
                                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build(),
                                HttpResponse.BodyHandlers.discarding());
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (Exception ex) {
                        publishFailures.incrementAndGet();
                    }
                }
                long t2 = System.nanoTime();
                snapshotNs.add(t1 - t0, now);
                publishNs.add(t2 - t1, now);
                clock.sleepWall((long) (options.publishMs() / options.speed() * 1e6), done);
            }
            cpuNs.put("publish", threads.getCurrentThreadCpuTime());
        });

        Thread centre = Thread.ofPlatform().name("stress-centre").unstarted(() -> {
            long next = Math.floorDiv(clock.now(), MINUTE_MS) * MINUTE_MS + MINUTE_MS;
            while (!done.get()) {
                long skips = clock.skips();
                clock.sleepUntil(next, done);
                if (done.get()) break;
                long now = clock.now();
                if (clock.skips() != skips) {
                    // the feed skipped a session break: the clock jumped, the thread did not stall
                    sessionBreaks.incrementAndGet();
                } else {
                    centreStartLagMs.add(now - next, next);
                    missedMinutes.addAndGet(Math.max(0, (now - next) / MINUTE_MS));
                }
                long t0 = System.nanoTime();
                engine.runCenter(now);
                centreNs.add(System.nanoTime() - t0, next);
                next = Math.floorDiv(clock.now(), MINUTE_MS) * MINUTE_MS + MINUTE_MS;
            }
            cpuNs.put("centre", threads.getCurrentThreadCpuTime());
        });

        long gcBefore = gcMillis();
        long gcCountBefore = gcCount();
        long wall = System.nanoTime();
        publisher.start();
        centre.start();
        long quotes = 0;
        long skippedMs = 0;
        long lastTs = first;
        long feedCpu0 = threads.getCurrentThreadCpuTime();
        while (!queue.isEmpty()) {
            Cursor cursor = queue.poll();
            long ts = cursor.ts();
            if (ts >= end) break;
            long gap = ts - clock.now();
            if (gap > SKIP_GAP_MS) {
                skippedMs += gap;
                clock.skipTo(ts);
            } else {
                clock.sleepUntil(ts, done);
            }
            quotes += cursor.apply(engine, quoteNs);
            feedLagMs.add(clock.now() - ts, ts);
            lastTs = ts;
            if (cursor.advance()) queue.add(cursor);
        }
        cpuNs.put("feed", threads.getCurrentThreadCpuTime() - feedCpu0);
        long endVirtual = clock.now();
        done.set(true);
        publisher.join();
        centre.join();
        double wallSeconds = (System.nanoTime() - wall) / 1e9;
        if (server != null) {
            server.stop(0);
            serverThreads.shutdownNow();
        }

        double virtualSeconds = (lastTs - first - skippedMs) / 1e3;
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("pacedFrom", LocalDateTime.ofInstant(Instant.ofEpochMilli(first), ZONE).toString());
        report.put("pacedTo", LocalDateTime.ofInstant(Instant.ofEpochMilli(lastTs), ZONE).toString());
        report.put("marketSeconds", round(virtualSeconds));
        report.put("wallSeconds", round(wallSeconds));
        report.put("achievedSpeed", round(virtualSeconds / wallSeconds));
        report.put("quotes", quotes);
        report.put("quotesPerMarketSecond", round(quotes / Math.max(virtualSeconds, 1e-9)));
        report.put("onQuoteMicros", quoteNs.summary(1e-3));
        report.put("feedLagMarketMs", feedLagMs.summary(1));
        report.put("feedLagWallMs", feedLagMs.summary(1 / options.speed()));
        report.put("snapshotMs", snapshotNs.summary(1e-6));
        report.put("serialiseAndPostMs", publishNs.summary(1e-6));
        report.put("publishedKbPerCycle", round(publishedBytes.get() / 1024.0 / Math.max(1, snapshotNs.size())));
        report.put("publishFailures", publishFailures.get());
        report.put("centreRunMs", centreNs.summary(1e-6));
        report.put("centreStartLagMarketMs", centreStartLagMs.summary(1));
        report.put("centreMissedMinutes", missedMinutes.get());
        report.put("sessionBreaksSkipped", sessionBreaks.get());
        Map<String, Object> cpu = new LinkedHashMap<>();
        cpuNs.forEach((name, ns) -> cpu.put(name, round(ns / 1e9 / wallSeconds)));
        report.put("cpuCoresByThread", cpu);
        report.put("gcMs", gcMillis() - gcBefore);
        report.put("gcCount", gcCount() - gcCountBefore);
        return new Paced(endVirtual, report);
    }

    private static long gcMillis() {
        long total = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            total += Math.max(0, bean.getCollectionTime());
        }
        return total;
    }

    private static long gcCount() {
        long total = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            total += Math.max(0, bean.getCollectionCount());
        }
        return total;
    }

    private static void print(Map<String, Object> report) {
        for (Map.Entry<String, Object> entry : report.entrySet()) {
            System.out.println("[stress] " + entry.getKey() + ": " + entry.getValue());
        }
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /** One chain's quotes, a research frame at a time, streamed from its exports. */
    private static final class Cursor {
        private final String chainId;
        private final Iterator<Path> files;
        private final Map<String, String> codes = new HashMap<>();
        private BufferedReader reader;
        private ReplayExport.Row pending;
        private List<ReplayExport.Row> batch;

        Cursor(String chainId, List<Path> files) {
            this.chainId = chainId;
            this.files = files.iterator();
        }

        long ts() {
            return batch.get(0).ts();
        }

        int tradingDay() {
            return batch.get(0).tradingDay();
        }

        /** Loads the next frame; false at the end of the last file. */
        boolean advance() throws IOException {
            ReplayExport.Row first = pending != null ? pending : nextRow();
            pending = null;
            if (first == null) {
                batch = null;
                return false;
            }
            List<ReplayExport.Row> rows = new ArrayList<>();
            rows.add(first);
            ReplayExport.Row row;
            while ((row = nextRow()) != null) {
                if (row.frame() != first.frame() || row.ts() != first.ts()) {
                    pending = row;
                    break;
                }
                rows.add(row);
            }
            batch = rows;
            return true;
        }

        private ReplayExport.Row nextRow() throws IOException {
            while (true) {
                if (reader == null) {
                    if (!files.hasNext()) return null;
                    reader = Files.newBufferedReader(files.next(), StandardCharsets.UTF_8);
                    reader.readLine();
                }
                String line = reader.readLine();
                if (line == null) {
                    reader.close();
                    reader = null;
                    continue;
                }
                ReplayExport.Row row = ReplayExport.parse(line, codes);
                if (row != null) return row;
            }
        }

        /** Applies the frame, futures first; returns how many quotes it pushed. */
        int apply(OptionPanelEngine engine, Samples timing) {
            ReplayExport.Row first = batch.get(0);
            long t0 = System.nanoTime();
            engine.onQuote(chainId, ReplayExport.quote(first.forward() - 0.5, first.forward() + 0.5,
                first.ts(), first.tradingDay()), false, first.ts());
            if (timing != null) timing.add(System.nanoTime() - t0, first.ts());
            for (ReplayExport.Row row : batch) {
                long t1 = System.nanoTime();
                engine.onQuote(row.code(), ReplayExport.quote(row.bid(), row.ask(), row.ts(), row.tradingDay()),
                    false, row.ts());
                if (timing != null) timing.add(System.nanoTime() - t1, row.ts());
            }
            return batch.size() + 1;
        }
    }

    /** Market time running {@code speed} times the wall clock; session breaks can be skipped. */
    static final class VirtualClock {
        private final double speed;
        private final long wallStart = System.nanoTime();
        private final AtomicLong origin;
        private final AtomicLong skips = new AtomicLong();

        VirtualClock(long startMs, double speed) {
            this.origin = new AtomicLong(startMs);
            this.speed = speed;
        }

        long now() {
            return origin.get() + (long) ((System.nanoTime() - wallStart) / 1e6 * speed);
        }

        void skipTo(long marketMs) {
            long ahead = marketMs - now();
            if (ahead > 0) {
                origin.addAndGet(ahead);
                skips.incrementAndGet();
            }
        }

        long skips() {
            return skips.get();
        }

        void sleepUntil(long marketMs, AtomicBoolean stop) {
            while (!stop.get()) {
                long gap = marketMs - now();
                if (gap <= 0) return;
                // short naps, so a skip of the market clock is seen at once
                LockSupport.parkNanos(Math.min((long) (gap / speed * 1e6), 20_000_000L));
            }
        }

        void sleepWall(long nanos, AtomicBoolean stop) {
            long until = System.nanoTime() + nanos;
            while (!stop.get()) {
                long left = until - System.nanoTime();
                if (left <= 0) return;
                LockSupport.parkNanos(Math.min(left, 20_000_000L));
            }
        }
    }

    /** Durations of one kind; written by one thread, read after it has stopped. */
    static final class Samples {
        private long[] values = new long[1024];
        private int size;
        private long max = Long.MIN_VALUE;
        private long maxAt;

        /** {@code atMs} is the market time of the sample, reported for the largest one. */
        void add(long value, long atMs) {
            if (size == values.length) values = Arrays.copyOf(values, size * 2);
            values[size++] = value;
            if (value > max) {
                max = value;
                maxAt = atMs;
            }
        }

        int size() {
            return size;
        }

        /** Count and percentiles, each multiplied by {@code scale}. */
        Map<String, Object> summary(double scale) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("n", size);
            if (size == 0) return out;
            long[] sorted = Arrays.copyOf(values, size);
            Arrays.sort(sorted);
            long total = 0;
            for (long value : sorted) total += value;
            out.put("mean", round(total * scale / size));
            out.put("p50", round(sorted[size / 2] * scale));
            out.put("p99", round(sorted[Math.min(size - 1, (int) (size * 0.99))] * scale));
            out.put("p999", round(sorted[Math.min(size - 1, (int) (size * 0.999))] * scale));
            out.put("max", round(sorted[size - 1] * scale));
            out.put("maxAt", LocalDateTime.ofInstant(Instant.ofEpochMilli(maxAt), ZONE).toString());
            return out;
        }
    }
}
