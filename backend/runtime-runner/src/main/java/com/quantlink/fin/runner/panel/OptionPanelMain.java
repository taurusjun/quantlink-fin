package com.quantlink.fin.runner.panel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.runner.centre.CentreAdjustLink;
import com.quantlink.fin.runner.centre.CentreAdjustmentFiles;
import com.quantlink.fin.runner.centre.CentreAdjustments;
import com.quantlink.fin.runner.centre.CentreFrame;
import com.quantlink.fin.runner.centre.CentrePublisher;
import com.quantlink.fin.runner.centre.CentreSubscriber;
import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.OptionExpiry;
import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.TradingSessions;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.quantlink.fin.runtime.process.StopRequest;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;
import com.quantlink.fin.runtime.quote.QuoteCenterMessageParser;
import com.quantlink.fin.runtime.quote.RedisRecordParser;
import com.quantlink.fin.runtime.quote.RedisSnapshotClient;

/**
 * The option panel process: Redis snapshot at start, quote center from then on,
 * one snapshot per chain published to the management plane every second.
 *
 * <p>The chains come from the snapshot itself: every key the quote cache holds
 * is a contract, and the futures plus the options of one product and month
 * form a chain. Strikes and contracts are not configured here, so the panel
 * follows the exchange's list. The trading calendar and the intraday phases
 * come from the management plane, which owns them.</p>
 *
 * <p>The management plane only stores and forwards what this process
 * publishes; every price and vol is computed here, in the runtime.</p>
 */
public final class OptionPanelMain {
    private static final Logger log = LoggerFactory.getLogger(OptionPanelMain.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * A futures key. The month has three digits on CZCE ({@code MA701}) and four
     * on every other exchange ({@code ag2702}); both are the year-month pair, so
     * the matcher accepts either and the rest of the code works on the four
     * digit form returned by {@link #monthOf}.
     */
    private static final Pattern FUTURES = Pattern.compile("^([A-Za-z]+)(\\d{3,4})$");

    /**
     * An option key. The exchanges spell these three ways, all of which occur in
     * the quote cache:
     *
     * <pre>
     *   ag2702C11000     SHFE, INE, CZCE: month and side joined to the strike
     *   i2511-C-620      DCE and GFEX: dashes around the side letter
     *   MA701C2400       CZCE: three digit month
     * </pre>
     *
     * The dashes are optional on each side, the month is three or four digits,
     * and the side letter is matched either case, so one pattern reads them all.
     * A key that does not match is not an option and is ignored.
     */
    private static final Pattern OPTION =
        Pattern.compile("^([A-Za-z]+)(\\d{3,4})-?([CP])-?(\\d+(?:\\.\\d+)?)$");

    /**
     * The year-month of a contract as {@code yymm}, from a three or four digit
     * code. A three digit code has a single digit year: CZCE {@code MA701} is
     * January 2027, so {@code 701} becomes {@code 2701}.
     */
    static int monthOf(String digits) {
        return digits.length() == 3 ? 2000 + Integer.parseInt(digits) : Integer.parseInt(digits);
    }
    private static final ObjectMapper JSON = new ObjectMapper();
    /** How often the front months are re-read; contracts roll once a month. */
    private static final long CHAIN_CHECK_MS = 60_000;
    /**
     * How far behind its product's freshest month an option month may be and
     * still be shown. One calendar day allows the month that closed yesterday
     * while its futures already rolled into the night session; anything older
     * has been abandoned by the market, which is what lc2701 was while lc2702
     * traded.
     */
    private static final long ABANDONED_AFTER_DAYS = 1;

    /** What the process reads from the management plane and publishes to it. */
    public interface ControlPlane {
        /** Trading days of one month, as the calendar reports them. */
        Set<LocalDate> tradingDays(int year, int month) throws IOException, InterruptedException;

        /** Intraday phases of an instrument's trading sessions. */
        List<TradingSessions.Phase> phases(String instrumentId) throws IOException, InterruptedException;

        /**
         * The instrument master, as the management plane stores it. Only used
         * when a local adapter feeds the panel, where there is no quote cache to
         * discover contracts from.
         */
        List<Map<String, Object>> instruments() throws IOException, InterruptedException;

        /** Stores one chain snapshot and forwards it; false when it did not arrive. */
        boolean publish(String json);

        /** The backup copy of a chain's quote centre in the live database, null when there is none. */
        String centerState(String chainId) throws IOException, InterruptedException;

        /** Backs a chain's quote centre up to the live database; false when it did not arrive. */
        boolean backupCenterState(String chainId, String json);

        /** Opens the centre service's socket (33 §5.2): pushes of confirmed adjustments, heartbeats. */
        CompletableFuture<WebSocket> dialCentreRuntime(WebSocket.Listener listener);

        /** One adjustment receipt of the centre service; the HTTP status, 0 when not reached. */
        int sendCentreReceipt(String json);
    }

    /**
     * Settings of the process; credentials only ever come from the environment.
     *
     * @param months the months to show, as product+month ({@code ag2702}); empty
     *               means the nearest not-yet-expired month of every product
     * @param stopFile a file whose appearance stops the process normally; empty
     *               means none (a host that can signal the process does not need it)
     */
    public record Settings(String redisHost, int redisPort, int redisTimeoutMillis,
                           String quoteCenterUrl, String quoteCenterUser, String quoteCenterPassword,
                           String aeronDir, String aeronChannel, int aeronStream, String aeronVenue,
                           String instrumentMaster, List<String> products, List<String> months,
                           double rate, long feedLossMs, long publishIntervalMs,
                           long fitIntervalMs, String centerStateDir, String stopFile,
                           Role role, String centreAeronDir, String centreServiceId) {

        public static Settings fromEnvironment(Role role) {
            return from(System.getenv(), role);
        }

        static Settings from(Map<String, String> env, Role role) {
            List<String> products = new ArrayList<>();
            for (String product : text(env, "QF_PANEL_PRODUCTS", "ag,au,al").split(",")) {
                String trimmed = product.trim().toLowerCase(Locale.ROOT);
                if (!trimmed.isEmpty()) products.add(trimmed);
            }
            List<String> months = new ArrayList<>();
            for (String month : text(env, "QF_PANEL_MONTHS", "").split(",")) {
                String trimmed = month.trim().toLowerCase(Locale.ROOT);
                if (!trimmed.isEmpty()) months.add(trimmed);
            }
            return new Settings(
                text(env, "QF_REDIS_HOST", ""),
                Integer.parseInt(text(env, "QF_REDIS_PORT", "6379")),
                Integer.parseInt(text(env, "QF_REDIS_TIMEOUT_MS", "5000")),
                text(env, "QF_MD_URL", ""),
                text(env, "QF_MD_USER", ""),
                text(env, "QF_MD_PWD", ""),
                text(env, "QF_PANEL_AERON_DIR", ""),
                text(env, "QF_PANEL_AERON_CHANNEL", "aeron:ipc"),
                Integer.parseInt(text(env, "QF_PANEL_AERON_STREAM", "1001")),
                text(env, "QF_PANEL_AERON_VENUE", ""),
                text(env, "QF_PANEL_INSTRUMENT_MASTER", ""),
                List.copyOf(products),
                List.copyOf(months),
                Double.parseDouble(text(env, "QF_PANEL_RATE", "0")),
                Long.parseLong(text(env, "QF_PANEL_FEED_LOSS_MS", "5000")),
                Long.parseLong(text(env, "QF_PANEL_PUBLISH_MS", "1000")),
                Long.parseLong(text(env, "QF_PANEL_FIT_MS", "3000")),
                text(env, "QF_PANEL_CENTER_DIR", "var/panel-center"),
                text(env, "QF_STOP_FILE", ""),
                role,
                text(env, "QF_CENTRE_AERON_DIR", ""),
                text(env, "QF_CENTRE_SERVICE_ID", "centre-" + hostName()));
        }

        private static String hostName() {
            try {
                String name = InetAddress.getLocalHost().getHostName();
                return name.replaceAll("[^A-Za-z0-9_.:-]", "-");
            } catch (IOException ex) {
                return "local";
            }
        }

        private static String text(Map<String, String> env, String key, String fallback) {
            String value = env.get(key);
            return value == null || value.isBlank() ? fallback : value.trim();
        }

        public boolean hasRedis() {
            return !redisHost.isBlank();
        }

        /** True when an instrument-master export is configured for expiry dates. */
        public boolean hasInstrumentMaster() {
            return !instrumentMaster.isBlank();
        }

        /** True when the local CTP adapter's Aeron stream is the quote source. */
        public boolean hasAeron() {
            return !aeronDir.isBlank();
        }

        /** True when the remote quote center is the quote source. */
        public boolean hasFeed() {
            return !quoteCenterUrl.isBlank() && !quoteCenterUser.isBlank()
                && !quoteCenterPassword.isBlank();
        }
    }

    /**
     * What this process is (docs/architecture/33 §4), fixed by its entry point. The
     * same program runs twice on a machine: as the centre service
     * ({@link com.quantlink.fin.runner.centre.CentreServiceMain}), the only place the
     * quote centre is computed, and as the display panel ({@link #main}), which shows
     * the centre service's frames. Both read the same chains from the same quote source.
     */
    public enum Role {
        /** computes every chain's centre, keeps its state, publishes a frame per chain per minute */
        CENTRE,
        /** publishes the panel snapshots; takes the centre from the centre service */
        PANEL
    }

    /** The display panel reads the centre stream this often; frames come once a minute. */
    private static final long CENTRE_POLL_MS = 200;
    /** The centre service's link work: dial when down, heartbeat when up, send waiting receipts (33 §5.2). */
    private static final long ADJUST_TICK_MS = 1_000;

    private final Settings settings;
    private final ControlPlane controlPlane;
    /** The venue's own expiry dates, or null when no export is configured. */
    private final InstrumentMaster master;
    /**
     * Each chain's centre between runs: a file under {@code QF_PANEL_CENTER_DIR}
     * and its backup in the live database. One for the process, shared by every
     * pipeline a chain roll builds.
     */
    private final CenterStore centers;

    public OptionPanelMain(Settings settings, ControlPlane controlPlane) {
        this.settings = settings;
        this.controlPlane = controlPlane;
        this.master = loadMaster(settings);
        this.centers = settings.role() == Role.PANEL ? CenterStore.none()
            : CenterStore.replicated(Path.of(settings.centerStateDir()), new CenterStore.Backup() {
            @Override
            public String load(String chainId) throws IOException, InterruptedException {
                return controlPlane.centerState(chainId);
            }

            @Override
            public boolean save(String chainId, String json) {
                return controlPlane.backupCenterState(chainId, json);
            }
        });
    }

    /** Reads the expiry master once, or returns null when none is configured. */
    private static InstrumentMaster loadMaster(Settings settings) {
        if (!settings.hasInstrumentMaster()) return null;
        try {
            InstrumentMaster loaded = InstrumentMaster.load(Path.of(settings.instrumentMaster()));
            log.info("[panel] instrument master {} covers {} products", settings.instrumentMaster(), loaded.products(), QuantLinkLog.event("fin.runner.system.option_panel_main"));
            return loaded;
        } catch (Exception ex) {
            // Without it the panel still runs on the calendar rule; say so once.
            log.warn("[panel] instrument master unreadable ({}); expiry falls back to the calendar rule", describe(ex), QuantLinkLog.event("fin.runner.system.option_panel_main"));
            return null;
        }
    }

    /** The display panel. */
    public static void main(String[] args) throws Exception {
        LoggingContext.install("option-panel");
        start(Role.PANEL);
    }

    /** Starts this program in {@code role}; the centre service's entry point calls it with {@link Role#CENTRE}. */
    public static void start(Role role) throws Exception {
        LoggingContext.install(role == Role.CENTRE ? "centre-service" : "option-panel");
        Settings settings = Settings.fromEnvironment(role);
        // Exactly one quote source. A host with its own CTP adapter reads that
        // adapter over Aeron and needs neither a quote cache nor the remote feed;
        // any other host reads the cache once and then follows the quote center.
        if (!settings.hasAeron()) {
            if (!settings.hasRedis()) {
                throw new IllegalStateException(
                    "either QF_PANEL_AERON_DIR or QF_REDIS_HOST is required: the panel needs a quote source");
            }
            if (!settings.hasFeed()) {
                throw new IllegalStateException(
                    "QF_MD_URL, QF_MD_USER and QF_MD_PWD are required when the quote center feeds the panel");
            }
        }
        Map<String, String> env = System.getenv();
        String baseUrl = env.getOrDefault("QF_CONTROL_PLANE_URL", "http://127.0.0.1:8080");
        String user = env.getOrDefault("QF_CONTROL_PLANE_USER", "");
        String password = env.getOrDefault("QF_CONTROL_PLANE_PASSWORD", "");
        new OptionPanelMain(settings, new HttpControlPlane(baseUrl, user, password)).run();
    }

    /**
     * Exits normally once the stop file appears, so the shutdown hook saves the
     * centres exactly as on SIGTERM. The check is a file lookup every half second
     * on its own daemon thread, away from the feed and the centre.
     */
    /** Reads the chains and starts publishing; runs until the process is stopped. */
    void run() throws Exception {
        // An Aeron host has no quote cache: the adapter's stream fills the books.
        RedisSnapshotClient redis = settings.hasAeron() ? null
            : new RedisSnapshotClient(settings.redisHost(), settings.redisPort(),
                settings.redisTimeoutMillis());
        if (redis != null) {
            Runtime.getRuntime().addShutdownHook(new Thread(redis::close, "qf-panel-redis"));
        }
        Pipeline pipeline = build(redis);
        AtomicReference<Pipeline> running = new AtomicReference<>(pipeline);
        boolean centreRole = settings.role() == Role.CENTRE;
        log.info("[panel] role {}, centre frames on Aeron stream {} in {}", settings.role(), AeronStreams.CENTRE_FRAME, (settings.centreAeronDir().isBlank() ? "the default Aeron dir"
                : settings.centreAeronDir()), QuantLinkLog.event("fin.runner.system.option_panel_main"));
        if (centreRole) {
            // a stopped process keeps the minutes of centre since its last block save
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                running.get().engine.saveCenters();
                centers.close();
            }, "qf-panel-center-save"));
        }
        if (!settings.stopFile().isBlank()) {
            StopRequest.watch(Path.of(settings.stopFile()), "panel");
        }
        // the centre has its own thread: a slow publish or a burst of quotes
        // must not move or skip its minute
        ScheduledExecutorService centre = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, centreRole ? "qf-centre" : "qf-panel-centre-reader");
            thread.setDaemon(true);
            return thread;
        });
        AutoCloseable centreLink;
        CentrePublisher curves = null;
        AtomicLong curveSeq = new AtomicLong();
        ScheduledExecutorService adjust = null;
        if (centreRole) {
            CentrePublisher publisher = new CentrePublisher(settings.centreAeronDir());
            AtomicLong seq = new AtomicLong();
            centreLink = publisher;
            curves = publisher;
            // the local copies first: an unreachable control plane never means "no adjustment"
            CentreAdjustments adjustments = new CentreAdjustments(
                new CentreAdjustmentFiles(Path.of(settings.centerStateDir())), controlPlane::sendCentreReceipt,
                settings.centreServiceId());
            adjustments.restore(pipeline.engine);
            centre.execute(() -> runCenter(running, publisher, seq, adjustments));
            scheduleCenter(centre, running, publisher, seq, adjustments);
            ScheduledExecutorService adjustThread = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "qf-centre-adjust");
                thread.setDaemon(true);
                return thread;
            });
            adjust = adjustThread;
            CentreAdjustLink link = new CentreAdjustLink(settings.centreServiceId(),
                () -> running.get().engine.chainIds(), controlPlane::dialCentreRuntime,
                node -> {
                    try {
                        adjustThread.execute(() -> {
                            if (adjustments.offer(node, running.get().engine)) {
                                // a new version is in the next frame at once, not at the next minute
                                centre.execute(() -> publishFrames(running.get().engine, publisher, seq, adjustments));
                            }
                        });
                    } catch (RejectedExecutionException ex) {
                        // the process is stopping
                    }
                });
            log.info("[centre] service id {}: adjustments pushed by the control plane, receipts and heartbeats sent back", settings.centreServiceId(), QuantLinkLog.event("fin.runner.system.option_panel_main"));
            adjustThread.scheduleWithFixedDelay(() -> {
                try {
                    link.tick(System.currentTimeMillis());
                    adjustments.flush(running.get().engine);
                } catch (RuntimeException ex) {
                    log.warn("[centre] adjustment link failed: {}", describe(ex), QuantLinkLog.event("fin.runner.system.option_panel_main"));
                }
            }, 0, ADJUST_TICK_MS, TimeUnit.MILLISECONDS);
        } else {
            CentreSubscriber subscriber = new CentreSubscriber(settings.centreAeronDir(),
                frame -> running.get().engine.onCentreFrame(frame, System.currentTimeMillis()),
                // the panel fits its own display curve, with the same code on the same quotes
                curve -> { });
            centreLink = subscriber;
            centre.scheduleWithFixedDelay(() -> {
                try {
                    while (subscriber.poll() > 0) {
                        // drain: a frame per chain per minute
                    }
                } catch (RuntimeException ex) {
                    log.warn("[panel] centre frame unreadable: {}", describe(ex), QuantLinkLog.event("fin.runner.system.option_panel_main"));
                }
            }, 0, CENTRE_POLL_MS, TimeUnit.MILLISECONDS);
        }
        long nextChainCheck = System.currentTimeMillis() + CHAIN_CHECK_MS;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                long now = System.currentTimeMillis();
                pipeline.publishFeedState(now);
                if (pipeline.engine.takeRebootstrapRequest()) {
                    pipeline.topUp(redis, now);
                }
                if (now >= nextChainCheck) {
                    nextChainCheck = now + CHAIN_CHECK_MS;
                    pipeline = rollChainsIfNeeded(redis, pipeline);
                    running.set(pipeline);
                }
                if (centreRole) {
                    // the centre service shows nothing; its frames go out on the centre thread, which
                    // owns the publisher. The fits run here: they must not hold up the centre's minute
                    CentrePublisher out = curves;
                    List<InstantCurveFrame> frames = pipeline.engine.instantCurves(now, curveSeq.incrementAndGet());
                    if (!frames.isEmpty()) {
                        centre.execute(() -> {
                            for (InstantCurveFrame frame : frames) out.publish(frame);
                        });
                    }
                    sleep(settings.publishIntervalMs());
                    continue;
                }
                for (Map<String, Object> chain : pipeline.engine.snapshot(now)) {
                    Map<String, Object> body = new LinkedHashMap<>(chain);
                    body.put("type", "option_panel");
                    body.put("computedBy", "runtime");
                    try {
                        controlPlane.publish(JSON.writeValueAsString(body));
                    } catch (Exception ex) {
                        // one lost update; the next snapshot carries the same state
                    }
                }
                sleep(settings.publishIntervalMs());
            }
        } finally {
            centre.shutdownNow();
            if (adjust != null) adjust.shutdownNow();
            pipeline.close();
            centreLink.close();
        }
    }

    /** Runs the centre at the next minute boundary, and again at each one after. */
    private static void scheduleCenter(ScheduledExecutorService centre, AtomicReference<Pipeline> running,
                                       CentrePublisher publisher, AtomicLong seq, CentreAdjustments adjustments) {
        long now = System.currentTimeMillis();
        long frame = OptionPanelEngine.CENTER_FRAME_MS;
        long next = Math.floorDiv(now, frame) * frame + frame;
        try {
            centre.schedule(() -> {
                runCenter(running, publisher, seq, adjustments);
                scheduleCenter(centre, running, publisher, seq, adjustments);
            }, next - now, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            // the process is stopping
        }
    }

    /** One minute of the centre service: run the due frames, then publish every chain's centre. */
    private static void runCenter(AtomicReference<Pipeline> running, CentrePublisher publisher, AtomicLong seq,
                                  CentreAdjustments adjustments) {
        long now = System.currentTimeMillis();
        OptionPanelEngine engine = running.get().engine;
        try {
            engine.runCenter(now);
        } catch (RuntimeException ex) {
            // a failed minute must not end the centre's thread; the next one runs as usual
            log.warn("[centre] centre frame failed: {}", describe(ex), QuantLinkLog.event("fin.runner.system.option_panel_main"));
        }
        publishFrames(engine, publisher, seq, adjustments);
    }

    /** Every chain's centre as it stands now; on the centre thread only. */
    private static void publishFrames(OptionPanelEngine engine, CentrePublisher publisher, AtomicLong seq,
                                      CentreAdjustments adjustments) {
        long now = System.currentTimeMillis();
        int unsent = 0;
        for (CentreFrame frame : engine.centreFrames(now, seq.incrementAndGet())) {
            adjustments.published(frame);
            if (!publisher.publish(frame)) unsent++;
        }
        if (unsent > 0) {
            // no reader yet, or one stalled; the next minute republishes the same centres
            log.warn("[centre] {} centre frames not delivered (no reader connected?)", unsent, QuantLinkLog.event("fin.runner.system.option_panel_main"));
        }
    }

    /**
     * The running panel: the chains it shows, the contracts it subscribes and
     * the engine that holds their state. Replaced as a whole when a chain
     * rolls to its next month, which is why it owns its own feed.
     */
    private final class Pipeline {
        final OptionPanelEngine engine;
        /** The quote-center session, or null when a local adapter feeds the panel. */
        final QuoteCenterFeed feed;
        /** The local CTP adapter's stream, or null when the quote center does. */
        final AeronPanelFeed aeron;
        final List<Chain> chains;
        final List<String> contracts;
        final Set<LocalDate> tradingDays;

        Pipeline(OptionPanelEngine engine, QuoteCenterFeed feed, AeronPanelFeed aeron,
                 List<Chain> chains, List<String> contracts, Set<LocalDate> tradingDays) {
            this.engine = engine;
            this.feed = feed;
            this.aeron = aeron;
            this.chains = chains;
            this.contracts = contracts;
            this.tradingDays = tradingDays;
        }

        void publishFeedState(long nowMs) {
            if (feed == null) return;      // an Aeron subscriber has no session to report
            engine.onFeed(feed.state(), feed.lastError(), feed.sessions(), nowMs);
        }

        /** Re-reads every subscribed contract after a chain rolled to a new trading day. */
        void topUp(RedisSnapshotClient redis, long nowMs) {
            if (redis == null) return;     // no cache on an Aeron host; the stream refills the books
            try {
                RedisSnapshotClient.Snapshot snapshot = redis.mget(contracts);
                Map<String, String> records = new LinkedHashMap<>();
                for (int i = 0; i < contracts.size(); i++) {
                    if (snapshot.values().get(i) != null) {
                        records.put(contracts.get(i), snapshot.values().get(i));
                    }
                }
                engine.onBootstrap(quotes(records), snapshot.millis(), nowMs);
            } catch (Exception ex) {
                engine.onBootstrapFailure(describe(ex), nowMs);
            }
        }

        void close() {
            engine.saveCenters();
            if (feed != null) feed.close();
            if (aeron != null) aeron.close();
        }
    }

    /**
     * Opens a pipeline for the chains the panel should show.
     *
     * <p>Two quote sources, chosen by configuration. A host that runs its own
     * CTP adapter reads that adapter's Aeron stream and needs no external
     * service; every other host reads the quote cache once and then follows the
     * quote center. The chains themselves come from whichever source can name
     * them: the instrument master for Aeron, the cache otherwise.</p>
     */
    private Pipeline build(RedisSnapshotClient redis) throws IOException, InterruptedException {
        long nowMs = System.currentTimeMillis();
        if (settings.hasAeron()) return buildFromAeron(nowMs);
        return buildFromQuoteCenter(redis, nowMs);
    }

    /** The local CTP adapter's stream is the quote source; the master names the chains. */
    private Pipeline buildFromAeron(long nowMs) throws IOException, InterruptedException {
        List<Chain> chains = chainsFromMaster();
        Set<LocalDate> tradingDays = tradingDays(chains);
        OptionPanelEngine engine = new OptionPanelEngine(
            chains.stream().map(Chain::spec).toList(), settings.rate(), tradingDays, nowMs,
            settings.fitIntervalMs(), centers, centreMode());
        AeronPanelFeed feed = new AeronPanelFeed(settings.aeronDir(), settings.aeronChannel(),
            settings.aeronStream(), settings.aeronVenue(),
            (instrumentId, quote) -> engine.onQuote(instrumentId, quote, false,
                System.currentTimeMillis()));
        // an Aeron subscriber has no session to report; the connection is the host itself
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, nowMs);
        return new Pipeline(engine, null, feed, chains, contractsOf(chains), tradingDays);
    }

    /** The quote cache gives the first screen, the quote center the updates. */
    private Pipeline buildFromQuoteCenter(RedisSnapshotClient redis, long nowMs)
            throws IOException, InterruptedException {
        long started = System.nanoTime();
        Map<String, String> records = discover(redis);
        long bootstrapMillis = (System.nanoTime() - started) / 1_000_000;
        List<Chain> chains = chains(records);
        Set<LocalDate> tradingDays = tradingDays(chains);
        OptionPanelEngine engine = new OptionPanelEngine(
            chains.stream().map(Chain::spec).toList(), settings.rate(), tradingDays, nowMs,
            settings.fitIntervalMs(), centers, centreMode());
        engine.onBootstrap(quotes(records), bootstrapMillis, nowMs);
        List<String> contracts = contractsOf(chains);
        QuoteCenterFeed feed = new QuoteCenterFeed(settings.quoteCenterUrl(), settings.quoteCenterUser(),
            settings.quoteCenterPassword(), new Listener(engine));
        feed.start(contracts);
        return new Pipeline(engine, feed, null, chains, contracts, tradingDays);
    }

    private OptionPanelEngine.CentreMode centreMode() {
        return settings.role() == Role.CENTRE ? OptionPanelEngine.CentreMode.COMPUTE
            : OptionPanelEngine.CentreMode.RECEIVE;
    }

    private static List<String> contractsOf(List<Chain> chains) {
        List<String> contracts = new ArrayList<>();
        for (Chain chain : chains) {
            contracts.add(chain.spec().underlyingId());
            contracts.addAll(chain.spec().terms().keySet());
        }
        return contracts;
    }

    /**
     * The chains the instrument master knows about. Used when the panel reads a
     * local adapter, where there is no quote cache to discover contracts from.
     * Only instruments of the configured products are considered.
     */
    private List<Chain> chainsFromMaster() throws IOException, InterruptedException {
        List<Map<String, Object>> instruments = controlPlane.instruments();
        Map<String, Double> ticks = optionTicks(instruments);
        Map<String, Set<Integer>> products = new LinkedHashMap<>();
        Map<String, Map<String, OptionPanelModel.Terms>> termsByUnderlying = new LinkedHashMap<>();
        for (Map<String, Object> row : instruments) {
            String id = String.valueOf(row.get("id"));
            String product = String.valueOf(row.get("product")).toLowerCase(Locale.ROOT);
            if (!settings.products().contains(product)) continue;
            Matcher option = OPTION.matcher(id);
            if (option.matches()) {
                Map<String, Object> strike = row;
                OptionPanelModel.Terms terms = new OptionPanelModel.Terms(id,
                    "C".equalsIgnoreCase(option.group(3)), number(strike.get("strike")));
                if (!(terms.strike() > 0)) continue;
                termsByUnderlying.computeIfAbsent(underlyingOf(option), key -> new LinkedHashMap<>())
                    .put(id, terms);
                continue;
            }
            Matcher futures = FUTURES.matcher(id);
            if (futures.matches()) {
                products.computeIfAbsent(product, key -> new TreeSet<>())
                    .add(monthOf(futures.group(2)));
            }
        }
        List<Chain> out = new ArrayList<>();
        LocalDate today = LocalDate.now(ZONE);
        for (Map.Entry<String, Set<Integer>> entry : products.entrySet()) {
            // the nearest month the master still lists options for
            List<Integer> months = new ArrayList<>(entry.getValue());
            Collections.sort(months);
            Chain built = chainFromMaster(entry.getKey(), months, termsByUnderlying, ticks, today);
            if (built != null) out.add(built);
        }
        if (out.isEmpty()) {
            throw new IOException("no chain in the instrument master for " + settings.products());
        }
        return out;
    }

    private Chain chainFromMaster(String product, List<Integer> months,
                                  Map<String, Map<String, OptionPanelModel.Terms>> terms,
                                  Map<String, Double> ticks, LocalDate today) throws IOException, InterruptedException {
        for (int month : months) {
            String underlyingId = product + month;
            // the master may spell the product in the exchange's case
            Map<String, OptionPanelModel.Terms> found = null;
            for (Map.Entry<String, Map<String, OptionPanelModel.Terms>> entry : terms.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(underlyingId)) {
                    found = entry.getValue();
                    underlyingId = entry.getKey();
                    break;
                }
            }
            if (found == null || found.isEmpty()) continue;
            LocalDate expiry = expiryDate(product, month);
            if (expiry.isBefore(today)) continue;
            List<TradingSessions.Phase> phases = controlPlane.phases(underlyingId);
            if (phases.isEmpty()) continue;
            OptionPanelEngine.ChainSpec spec = new OptionPanelEngine.ChainSpec(
                underlyingId, new LinkedHashMap<>(found), expiry, phases, settings.feedLossMs(),
                optionTick(underlyingId, ticks));
            log.info("[panel] chain {} options {} expiry {} phases {} (instrument master)", underlyingId, found.size(), expiry, phases.size(), QuantLinkLog.event("fin.runner.system.option_panel_main"));
            return new Chain(spec);
        }
        return null;
    }

    private static double number(Object value) {
        if (value instanceof Number number) return number.doubleValue();
        try {
            return value == null ? 0 : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /**
     * Re-reads which chains the panel should show. Option contracts expire and
     * the front month moves: without this the panel would keep showing the
     * month it was started with, forever. A failed refresh keeps the running
     * pipeline rather than blanking the page.
     */
    private Pipeline rollChainsIfNeeded(RedisSnapshotClient redis, Pipeline current) {
        try {
            // An Aeron host has no quote cache to discover contracts from; the
            // chain list comes from the instrument master, same as at startup.
            List<Chain> chains = redis == null ? chainsFromMaster() : chains(discover(redis));
            if (sameChains(chains, current.chains)) return current;
            // the next engine restores every chain it keeps from the store
            current.engine.saveCenters();
            Pipeline next = build(redis);
            log.info("[panel] chain set changed; now {} subscriptions, was {}", next.contracts.size(), current.contracts.size(), QuantLinkLog.event("fin.runner.system.option_panel_main"));
            current.close();
            return next;
        } catch (Exception ex) {
            log.warn("[panel] chain refresh failed, keeping the current chains: {}", describe(ex), QuantLinkLog.event("fin.runner.system.option_panel_main"));
            return current;
        }
    }

    private static boolean sameChains(List<Chain> next, List<Chain> current) {
        if (next.size() != current.size()) return false;
        for (int i = 0; i < next.size(); i++) {
            OptionPanelEngine.ChainSpec left = next.get(i).spec();
            OptionPanelEngine.ChainSpec right = current.get(i).spec();
            if (!left.underlyingId().equals(right.underlyingId())
                || !left.expiryDate().equals(right.expiryDate())
                || !left.terms().keySet().equals(right.terms().keySet())) {
                return false;
            }
        }
        return true;
    }

    /** Forwards one push of the feed into the engine that is running. */
    private static final class Listener implements QuoteCenterFeed.Listener {
        private final OptionPanelEngine engine;

        Listener(OptionPanelEngine engine) {
            this.engine = engine;
        }

        @Override
        public void onSnapshot() {
            // the publish loop republishes the session state every second
        }

        @Override
        public void onQuote(QuoteCenterMessageParser.Parsed message) {
            engine.onQuote(message.instrumentId(), message.quote(), message.snapshot(),
                System.currentTimeMillis());
        }
    }

    /**
     * Reads everything the configured products quote, futures and options of
     * every month. A fixed list of months narrows the read to those contracts
     * instead of the whole product.
     *
     * <p>Product codes are lower case in configuration, but the exchanges are
     * not consistent: SHFE, INE, DCE and GFEX quote lower case ({@code ag2702})
     * while CZCE quotes upper case ({@code MA701}). Both spellings are scanned
     * for every product, so a CZCE product is found by its configured name.</p>
     *
     * <p>The pattern is only a coarse filter: {@code p*} also matches {@code pb},
     * {@code pg} and five other products, and {@code a*} matches six. Every key
     * is therefore checked against the configured product exactly, or the chain
     * would silently mix unrelated products and read tens of thousands of keys
     * it does not want.</p>
     */
    private Map<String, String> discover(RedisSnapshotClient redis) throws IOException {
        List<String> patterns = new ArrayList<>();
        if (!settings.months().isEmpty()) {
            // an explicitly requested month is read on its own, never guessed
            patterns.addAll(settings.months());
        } else {
            for (String product : settings.products()) {
                patterns.add(product);
                patterns.add(product.toUpperCase(Locale.ROOT));
            }
        }
        List<String> keys = new ArrayList<>();
        for (String pattern : patterns) {
            for (String key : redis.keys(pattern + "*")) {
                if (!isWanted(key)) continue;
                if (FUTURES.matcher(key).matches() || OPTION.matcher(key).matches()) keys.add(key);
            }
        }
        if (keys.isEmpty()) return Map.of();
        RedisSnapshotClient.Snapshot snapshot = redis.mget(keys);
        Map<String, String> records = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            if (snapshot.values().get(i) != null) records.put(keys.get(i), snapshot.values().get(i));
        }
        return records;
    }

    /**
     * True when a key belongs to a configured product or a requested month.
     * The product part is compared exactly, so {@code pb2701} is not taken for
     * the configured {@code p}, and {@code ag2701} is not taken for {@code a}.
     */
    private boolean isWanted(String key) {
        Matcher futures = FUTURES.matcher(key);
        Matcher option = OPTION.matcher(key);
        Matcher matcher = futures.matches() ? futures : option.matches() ? option : null;
        if (matcher == null) return false;
        String product = matcher.group(1).toLowerCase(Locale.ROOT);
        if (!settings.months().isEmpty()) {
            return settings.months().contains(product + monthOf(matcher.group(2)))
                || settings.months().contains(matcher.group(1) + matcher.group(2));
        }
        return settings.products().contains(product);
    }

    /**
     * One chain per product: the nearest month whose options have not expired
     * and which quotes both futures and options in the snapshot. A month whose
     * options expired still has quotes in the cache, so it cannot be trusted to
     * be the front month.
     */
    private List<Chain> chains(Map<String, String> records) throws IOException, InterruptedException {
        // One calendar lookup per month, not one per contract group: a 20 product
        // sweep covers hundreds of months and each lookup is an HTTP round trip.
        // keyed on product and month: two products can share a month number with
        // different expiry dates
        Map<String, LocalDate> expiries = new HashMap<>();
        ExpiryLookup cached = (product, month) -> expiries.computeIfAbsent(product + month, key -> {
            try {
                return expiryDate(product, month);
            } catch (IOException | InterruptedException ex) {
                throw new ExpiryUnavailable(month, ex);
            }
        });
        List<ChainSpec> drafts;
        try {
            drafts = chainSpecs(records, LocalDate.now(ZONE), cached, settings.months());
        } catch (ExpiryUnavailable ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            throw (IOException) cause;
        }
        Map<String, Double> ticks = optionTicks(controlPlane.instruments());
        List<Chain> out = new ArrayList<>();
        for (ChainSpec draft : drafts) {
            List<TradingSessions.Phase> phases = controlPlane.phases(draft.spec().underlyingId());
            if (phases.isEmpty()) {
                throw new IOException("no trading phases for " + draft.spec().underlyingId());
            }
            OptionPanelEngine.ChainSpec spec = new OptionPanelEngine.ChainSpec(
                draft.spec().underlyingId(), draft.spec().terms(), draft.expiry(), phases,
                settings.feedLossMs(), optionTick(draft.spec().underlyingId(), ticks));
            out.add(new Chain(spec));
            log.info("[panel] chain {} options {} expiry {} phases {}", spec.underlyingId(), spec.terms().size(), spec.expiryDate(), phases.size(), QuantLinkLog.event("fin.runner.system.option_panel_main"));
        }
        if (out.isEmpty()) {
            throw new IOException("no chain with both futures and live options in the snapshot: "
                + records.size() + " keys");
        }
        return out;
    }

    /** Dates an option expiry, from the product and delivery month. */
    interface ExpiryLookup {
        LocalDate expiry(String product, int deliveryMonth) throws IOException, InterruptedException;
    }

    /**
     * The chain of every product that has one, from the snapshot alone: which
     * contracts a chain holds, which month is its front month and when its
     * options expire. A chain without a futures quote or without a live option
     * month is left out; of one product only the nearest live month is used.
     */
    static List<ChainSpec> chainSpecs(Map<String, String> records, LocalDate today, ExpiryLookup expiryOf)
            throws IOException, InterruptedException {
        return chainSpecs(records, today, expiryOf, List.of());
    }

    /**
     * The chain of every product, or of the requested months when {@code wanted}
     * is not empty. A requested month is shown as asked even when a nearer month
     * still has live options: the caller picked it on purpose.
     */
    static List<ChainSpec> chainSpecs(Map<String, String> records, LocalDate today, ExpiryLookup expiryOf,
                                      List<String> wanted) throws IOException, InterruptedException {
        // One pass over the snapshot builds everything: which futures exist, their
        // years-months, and the options of each contract. A pass per month over
        // every record would be quadratic, and a 20 product sweep holds thousands
        // of contracts.
        Map<String, TreeMap<Integer, String>> months = new LinkedHashMap<>();
        // underlying key -> its options, filled as the same pass walks the records
        Map<String, Map<String, OptionPanelModel.Terms>> termsByUnderlying = new LinkedHashMap<>();
        // underlying key -> the newest exchange time among its option quotes. A
        // month whose book stopped days ago is not the month the market trades;
        // lc2701 sat two days behind while lc2702 was live.
        Map<String, Long> freshestByUnderlying = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : records.entrySet()) {
            String key = entry.getKey();
            OptionQuote quote = RedisRecordParser.parse(key, entry.getValue()).quote();
            if (quote == null) continue;
            Matcher option = OPTION.matcher(key);
            if (option.matches()) {
                // The underlying is the product and month of the key itself: ag2702C11000
                // -> ag2702, i2511-C-620 -> i2511, MA701C2400 -> MA701. Keeping the
                // exact spelling means p2701 never takes P2701's options.
                String underlyingId = underlyingOf(option);
                termsByUnderlying
                    .computeIfAbsent(underlyingId, id -> new LinkedHashMap<>())
                    .put(key, new OptionPanelModel.Terms(key,
                        "C".equalsIgnoreCase(option.group(3)), Double.parseDouble(option.group(4))));
                freshestByUnderlying.merge(underlyingId, quote.eventTimeMs(), Math::max);
                continue;
            }
            Matcher futures = FUTURES.matcher(key);
            if (!futures.matches()) continue;
            // products are grouped case-insensitively: CZCE quotes MA701, others ag2702
            String product = futures.group(1).toLowerCase(Locale.ROOT);
            months.computeIfAbsent(product, id -> new TreeMap<>())
                .put(monthOf(futures.group(2)), key);
        }
        List<ChainSpec> out = new ArrayList<>();
        for (Map.Entry<String, TreeMap<Integer, String>> entry : months.entrySet()) {
            String product = entry.getKey();
            // Which months are still being quoted. A month whose book stopped far
            // behind its product's freshest month has been abandoned: lc2701 sat
            // two days back while lc2702 traded. The calendar still gives it an
            // expiry, so the calendar alone would keep showing a dead chain.
            LocalDate freshest = null;
            for (String underlyingId : entry.getValue().values()) {
                Long stamp = freshestByUnderlying.get(underlyingId);
                LocalDate day = quotedDay(stamp);
                if (day != null && (freshest == null || day.isAfter(freshest))) freshest = day;
            }
            for (Map.Entry<Integer, String> monthEntry : entry.getValue().entrySet()) {
                int month = monthEntry.getKey();
                // the chain is named after the real contract, keeping the exchange's case
                String underlyingId = monthEntry.getValue();
                if (!wanted.isEmpty() && !wanted.contains(product + month)) continue;
                Map<String, OptionPanelModel.Terms> terms =
                    termsByUnderlying.getOrDefault(underlyingId, Map.of());
                if (terms.isEmpty()) continue;
                LocalDate quotedOn = quotedDay(freshestByUnderlying.get(underlyingId));
                if (freshest != null && quotedOn != null
                    && quotedOn.isBefore(freshest.minusDays(ABANDONED_AFTER_DAYS))) {
                    log.warn("[panel] {} last quoted {}, the market moved to {}; skipped", underlyingId, quotedOn, freshest, QuantLinkLog.event("fin.runner.system.option_panel_main"));
                    continue;
                }
                LocalDate expiry = expiryOf.expiry(product, month);
                if (expiry.isBefore(today)) {
                    log.warn("[panel] {} options expired {}", underlyingId, expiry, QuantLinkLog.event("fin.runner.system.option_panel_main"));
                    continue;
                }
                out.add(new ChainSpec(new OptionPanelEngine.ChainSpec(underlyingId,
                    new LinkedHashMap<>(terms), expiry, List.of(), 0, Double.NaN), expiry));
                // a fixed list keeps every month asked for; otherwise only the nearest live one
                if (wanted.isEmpty()) break;
            }
        }
        return out;
    }

    /** The calendar day of an exchange timestamp, or null when there is none. */
    private static LocalDate quotedDay(Long eventTimeMs) {
        return eventTimeMs == null || eventTimeMs <= 0 ? null
            : Instant.ofEpochMilli(eventTimeMs).atZone(ZONE).toLocalDate();
    }

    /** The underlying contract of an option key: its product and month, as spelled. */
    private static String underlyingOf(Matcher option) {
        return option.group(1) + option.group(2);
    }

    private record Chain(OptionPanelEngine.ChainSpec spec) {
    }

    /** A chain before its trading phases are known. */
    record ChainSpec(OptionPanelEngine.ChainSpec spec, LocalDate expiry) {
    }

    /** Expiry of the options of a delivery month: fifth-to-last trading day of the month before. */
    /**
     * The last trading day of a month's options.
     *
     * <p>The master states it when available, because each exchange expires its
     * options differently and the SHFE rule below is wrong for the others: on
     * the real data it put CZCE's January options two weeks late and DCE's nine
     * days late. The calendar rule stays as the fallback for a month the master
     * does not list.</p>
     */
    LocalDate expiryDate(String product, int deliveryMonth) throws IOException, InterruptedException {
        if (master != null && master.has(product, deliveryMonth)) {
            return master.expiry(product, deliveryMonth);
        }
        YearMonth delivery = YearMonth.of(2000 + deliveryMonth / 100, deliveryMonth % 100);
        YearMonth month = delivery.minusMonths(1);
        return OptionExpiry.shfe(delivery,
            controlPlane.tradingDays(month.getYear(), month.getMonthValue()));
    }

    /**
     * The options' price tick of every underlying, from the {@code tick_size}
     * of its option rows in the instruments table, keyed on the lower-cased
     * underlying ({@code ag2702}). Every strike of a month trades on one tick;
     * should two rows disagree, the finer one keeps the band floor conservative.
     * A row without a positive tick is not counted.
     */
    static Map<String, Double> optionTicks(List<Map<String, Object>> instruments) {
        Map<String, Double> out = new HashMap<>();
        for (Map<String, Object> row : instruments) {
            Matcher option = OPTION.matcher(String.valueOf(row.get("id")));
            if (!option.matches()) continue;
            double tick = number(row.get("tick_size"));
            if (!(tick > 0)) continue;
            out.merge(underlyingOf(option).toLowerCase(Locale.ROOT), tick, Math::min);
        }
        return out;
    }

    /**
     * The options' price tick of a chain; NaN when the instruments table has
     * none, and the chain then shows no centre rather than a band on a guessed tick.
     */
    private static double optionTick(String underlyingId, Map<String, Double> ticks) {
        Double tick = ticks.get(underlyingId.toLowerCase(Locale.ROOT));
        if (tick == null) {
            log.warn("[panel] no option tick_size for {} in the instruments table; its centre stays off", underlyingId, QuantLinkLog.event("fin.runner.system.option_panel_main"));
            return Double.NaN;
        }
        return tick;
    }

    /** Trading days of the months the chains need: their expiry month and the days they trade in. */
    private Set<LocalDate> tradingDays(List<Chain> chains) throws IOException, InterruptedException {
        Set<LocalDate> days = new TreeSet<>();
        LocalDate today = LocalDate.now(ZONE);
        YearMonth current = YearMonth.from(today);
        // the previous month too: a restored centre counts trading days back to its last update
        for (YearMonth month : List.of(current.minusMonths(1), current, current.plusMonths(1),
            current.plusMonths(2))) {
            days.addAll(controlPlane.tradingDays(month.getYear(), month.getMonthValue()));
        }
        for (Chain chain : chains) {
            YearMonth expiryMonth = YearMonth.from(chain.spec().expiryDate());
            days.addAll(controlPlane.tradingDays(expiryMonth.getYear(), expiryMonth.getMonthValue()));
        }
        return days;
    }

    /**
     * The calendar could not date an option expiry. {@link com.quantlink.fin.runtime.panel.OptionExpiry}
     * declares no checked exception, so the failure is carried out of the
     * lookup and unwrapped at the call site.
     */
    private static final class ExpiryUnavailable extends RuntimeException {
        ExpiryUnavailable(int month, Exception cause) {
            super("no option expiry for month " + month, cause);
        }
    }

    /** The quotes of a snapshot, by instrument id. */
    private static Map<String, OptionQuote> quotes(Map<String, String> records) {
        Map<String, OptionQuote> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : records.entrySet()) {
            OptionQuote quote = RedisRecordParser.parse(entry.getKey(), entry.getValue()).quote();
            if (quote != null) out.put(entry.getKey(), quote);
        }
        return out;
    }

    /** True when a snapshot record is a usable quote of that key's contract. */
    private static boolean isQuote(String key, String json) {
        return RedisRecordParser.parse(key, json).quote() != null;
    }

    static String describe(Exception ex) {
        return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** Reads the calendar and the session phases from the management plane, publishes snapshots to it. */
    static final class HttpControlPlane implements ControlPlane {
        private final String baseUrl;
        private final String user;
        private final String password;
        private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

        HttpControlPlane(String baseUrl, String user, String password) {
            this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            this.user = user;
            this.password = password;
        }

        @Override
        public Set<LocalDate> tradingDays(int year, int month) throws IOException, InterruptedException {
            JsonNode body = JSON.readTree(get("/api/v1/calendar/month?year=" + year + "&month=" + month));
            Set<LocalDate> days = new TreeSet<>();
            for (JsonNode day : body.path("days")) {
                if (day.path("trading").asBoolean(false)) days.add(LocalDate.parse(day.path("date").asText()));
            }
            if (days.isEmpty()) throw new IOException("calendar month " + year + "-" + month + " is empty");
            return days;
        }

        @Override
        public List<TradingSessions.Phase> phases(String instrumentId)
                throws IOException, InterruptedException {
            JsonNode body = JSON.readTree(get("/api/v1/calendar/session-clock?instrumentId="
                + URLEncoder.encode(instrumentId, StandardCharsets.UTF_8)));
            List<TradingSessions.Phase> out = new ArrayList<>();
            for (JsonNode phase : body.path("sessions")) {
                String type = phase.path("type").asText("");
                LocalTime start = LocalTime.parse(phase.path("start").asText(""));
                LocalTime end = LocalTime.parse(phase.path("end").asText(""));
                out.add(new TradingSessions.Phase(type, start, end, phase.path("tradable").asBoolean(true)));
            }
            return out;
        }

        @Override
        public List<Map<String, Object>> instruments() throws IOException, InterruptedException {
            JsonNode body = JSON.readTree(get("/api/v1/instruments"));
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode row : body) {
                Map<String, Object> view = new LinkedHashMap<>();
                for (String field : List.of("id", "exchange", "product", "instrument_type",
                    "underlying_id", "expiry", "strike", "call_put", "tick_size", "active")) {
                    JsonNode value = row.path(field);
                    if (value.isMissingNode() || value.isNull()) continue;
                    view.put(field, value.isNumber() ? value.numberValue() : value.asText());
                }
                out.add(view);
            }
            return out;
        }

        @Override
        public boolean publish(String json) {
            try {
                HttpResponse<String> response = post("/api/v1/option-panel/state", json);
                return response.statusCode() >= 200 && response.statusCode() < 300;
            } catch (Exception ex) {
                return false;
            }
        }

        @Override
        public String centerState(String chainId) throws IOException, InterruptedException {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + centerPath(chainId)))
                .timeout(Duration.ofSeconds(5))
                .GET();
            authorize(builder);
            HttpResponse<String> response = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 404) return null;
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException(centerPath(chainId) + " HTTP " + response.statusCode());
            }
            return response.body();
        }

        @Override
        public boolean backupCenterState(String chainId, String json) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + centerPath(chainId)))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
                authorize(builder);
                HttpResponse<String> response = http.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                return response.statusCode() >= 200 && response.statusCode() < 300;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            } catch (IOException ex) {
                return false;
            }
        }

        @Override
        public CompletableFuture<WebSocket> dialCentreRuntime(WebSocket.Listener listener) {
            String ticket;
            try {
                ticket = JSON.readTree(get("/api/v1/ws-ticket")).path("ticket").asText("");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return CompletableFuture.failedFuture(ex);
            } catch (IOException ex) {
                return CompletableFuture.failedFuture(ex);
            }
            if (ticket.isEmpty()) return CompletableFuture.failedFuture(new IOException("no socket ticket issued"));
            URI uri = URI.create(baseUrl.replaceFirst("^http", "ws") + "/ws/centre-runtime");
            return http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .header("Cookie", "QF_WS_TICKET=" + ticket)
                .buildAsync(uri, listener);
        }

        @Override
        public int sendCentreReceipt(String json) {
            try {
                return post("/api/v1/centre-runtime/adjustments/receipts", json).statusCode();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return 0;
            } catch (IOException ex) {
                return 0;
            }
        }

        private static String centerPath(String chainId) {
            return "/api/v1/option-panel/center-state/" + URLEncoder.encode(chainId, StandardCharsets.UTF_8);
        }

        private String get(String path) throws IOException, InterruptedException {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .GET();
            authorize(builder);
            HttpResponse<String> response = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException(path + " HTTP " + response.statusCode());
            }
            return response.body();
        }

        private HttpResponse<String> post(String path, String json)
                throws IOException, InterruptedException {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            authorize(builder);
            return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }

        private void authorize(HttpRequest.Builder builder) {
            if (user.isEmpty()) return;
            builder.header("Authorization", "Basic " + Base64.getEncoder()
                .encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8)));
        }
    }
}
