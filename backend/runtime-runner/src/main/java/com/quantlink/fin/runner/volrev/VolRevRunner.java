package com.quantlink.fin.runner.volrev;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.AeronVenueMarketDataPort;
import com.quantlink.fin.aeron.MarketDataEnvelope;
import com.quantlink.fin.aeron.OrderUpdateEnvelope;
import com.quantlink.fin.aeron.TradeEnvelope;
import com.quantlink.fin.runner.AeronOrderGateway;
import com.quantlink.fin.runner.ControlPlaneClient;
import com.quantlink.fin.runner.DeploymentConfigLoader;
import com.quantlink.fin.runner.OrderGateway;
import com.quantlink.fin.runner.OrderGatewayFactory;
import com.quantlink.fin.runner.RunnerConfig;
import com.quantlink.fin.runner.StrategyPnlPublisher;
import com.quantlink.fin.sbe.MarkSource;
import com.quantlink.fin.runner.centre.CentreFrame;
import com.quantlink.fin.runner.centre.CentreSubscriber;
import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.process.StopRequest;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;
import com.quantlink.fin.runtime.quote.QuoteCenterMessageParser;
import com.quantlink.fin.runtime.quote.QuoteContracts;
import com.quantlink.fin.runtime.quote.RedisRecordParser;
import com.quantlink.fin.runtime.quote.RedisSnapshotClient;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.panel.OptionExpiry;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import io.aeron.Aeron;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Process of the {@code vol_reversion} strategy (docs/architecture/32).
 *
 * <p>Threads: the Aeron market-data thread feeds the event queue; the strategy
 * thread owns {@link VolRevEngine} and is the only one that touches it; the centre
 * reader takes the centre service's frames (docs/architecture/33 §4: the strategy
 * never computes a centre itself); the state thread does
 * everything that may block (control plane, Redis, files). Positions are never
 * flattened on shutdown: they carry across days.</p>
 */
public final class VolRevRunner {
    private static final Logger log = LoggerFactory.getLogger(VolRevRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long TIMER_MS = 200;
    private static final long PUBLISH_MS = 1_000;
    private static final long SNAPSHOT_MS = 5_000;
    private static final long CONFIG_MS = 5_000;
    private static final long ANCHOR_RETRY_MS = 30_000;
    private static final long CENTRE_POLL_MS = 100;
    /** The strategy thread answers a stress request within one queue drain. */
    private static final long STRESS_WAIT_MS = 5_000;
    /** The gateway's position book loads from the control plane after start. */
    private static final long RECONCILE_AFTER_MS = 15_000;

    private final RunnerConfig config;
    private final ControlPlaneClient client;
    private final String strategyId;
    private final BlockingQueue<Runnable> events = new LinkedBlockingQueue<>();
    private AeronOrderGateway aeronGateway;
    /** Latest price of each contract as received, for the gateway's price cage; written by the feed threads. */
    private final Map<String, Double> referencePrices = new ConcurrentHashMap<>();
    private record FillIv(String accountId, String tradeId, long clientOrderId, double iv) {}
    private final ConcurrentLinkedQueue<FillIv> fillIvs = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String[]> alerts = new ConcurrentLinkedQueue<>();
    private final AtomicReference<VolRevEngine.State> latestState = new AtomicReference<>();
    private final AtomicReference<VolRevEngine.ControlStatus> latestControls = new AtomicReference<>();
    /** The control revision last handed to the strategy thread; the state file's at start. */
    private volatile long fetchedControlRevision;
    private final Path stateFile;
    /** The chains this strategy trades, by their futures code. */
    private final List<String> underlyings = new ArrayList<>();
    private final Set<String> schemeWarned = ConcurrentHashMap.newKeySet();
    private CentreSubscriber centres;
    private final Map<String, LocalDate> anchored = new HashMap<>();
    private final Map<String, Long> anchorTriedAt = new HashMap<>();
    private TradingDayClock clock;
    private VolRevEngine engine;
    private OrderGateway gateway;
    private StrategyPnlPublisher publisher;
    private Aeron mdAeron;
    private AeronVenueMarketDataPort mdPort;
    private RedisSnapshotClient redis;
    /** Set when quotes come from the quote service instead of a local adapter over Aeron. */
    private QuoteCenterFeed quoteFeed;
    private volatile boolean running = true;
    private volatile boolean reconcileBlocked;
    private volatile String chainsKey;
    private volatile String loadedVersion;

    private VolRevRunner(RunnerConfig config) {
        this.config = config;
        this.client = new ControlPlaneClient(config);
        this.strategyId = config.strategyId();
        String dir = env("QF_VOLREV_STATE_DIR", "var/volrev");
        this.stateFile = Path.of(dir, strategyId + ".json");
    }

    public static void run(RunnerConfig config) throws Exception {
        VolRevRunner runner = new VolRevRunner(config);
        runner.start();
    }

    private void start() throws Exception {
        VolRevConfig volConfig = VolRevConfig.parse(config.get("strategyConfigJson", "{}"));
        chainsKey = volConfig.chainsKey();
        loadedVersion = config.version();
        List<Map<String, Object>> instruments = client.instruments();
        List<LocalDate> days = calendar(volConfig, instruments);
        clock = new TradingDayClock(days);
        List<VolRevEngine.ChainSpec> specs = new ArrayList<>();
        for (VolRevConfig.Chain chain : volConfig.chains()) {
            VolRevEngine.ChainSpec spec = spec(chain.underlying(), instruments, days,
                phases(client.sessionClock(chain.underlying())));
            specs.add(spec);
            underlyings.add(spec.underlying());
            log.info("[volrev] chain {} mode={} expiry={} optionTick={} multipliers={}/{}", spec.underlying(),
                chain.mode(), spec.optionExpiry(), spec.optionTick(), spec.optionMultiplier(),
                spec.futuresMultiplier(), QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
        }
        gateway = OrderGatewayFactory.create(config, client);
        if (!(gateway instanceof AeronOrderGateway aeronGateway)) {
            throw new IllegalStateException("vol_reversion needs the Aeron order gateway");
        }
        this.aeronGateway = aeronGateway;
        // the price cage checks an order against the quotes this strategy trades on
        aeronGateway.useReferencePrices(id -> referencePrices.getOrDefault(id, 0.0));
        engine = new VolRevEngine(strategyId, volConfig, specs, clock, new VolRevEngine.Orders() {
            @Override
            public long submit(OrderIntent intent) throws Exception {
                Long id = gateway.submit(intent);
                if (id == null || id <= 0) throw new IllegalStateException("gateway returned no order id");
                return id;
            }

            @Override
            public double alignPrice(String instrumentId, Side side, double price) {
                return gateway.alignPrice(instrumentId, side, price);
            }
        }, (code, instrument, message) -> alerts.add(new String[] {code, instrument, message}));
        VolRevEngine.State saved = loadState();
        engine.restore(saved);
        fetchedControlRevision = engine.controlRevision();
        aeronGateway.addExecutionListener(new AeronOrderGateway.ExecutionListener() {
            @Override
            public void onOrderUpdate(OrderUpdateEnvelope update) {
                events.add(() -> engine.onOrderStatus(update.clientOrderId(), update.status(), update.filledQty(),
                    update.reason()));
            }

            @Override
            public void onTrade(TradeEnvelope trade) {
                Side side = "SELL".equalsIgnoreCase(trade.side()) || "S".equalsIgnoreCase(trade.side())
                    ? Side.SELL : Side.BUY;
                events.add(() -> {
                    engine.onTrade(trade.clientOrderId(), trade.tradeId(), trade.instrumentId(), side, trade.price(),
                        trade.qty(), trade.fee());
                    double iv = engine.fillIv(trade.instrumentId(), trade.price(), trade.timestampNanos() / 1_000_000L);
                    if (Double.isFinite(iv) && iv > 0)
                        fillIvs.add(new FillIv(trade.accountId(), trade.tradeId(), trade.clientOrderId(), iv));
                });
            }
        });
        if (config.aeronDir() != null && !config.aeronDir().isBlank()) {
            publisher = new StrategyPnlPublisher(config.aeronDir());
        }
        String redisHost = env("QF_REDIS_HOST", "");
        if (!redisHost.isBlank()) {
            redis = new RedisSnapshotClient(redisHost, Integer.parseInt(env("QF_REDIS_PORT", "6379")),
                Integer.parseInt(env("QF_REDIS_TIMEOUT_MS", "5000")));
        }
        subscribeMarketData(specs);
        client.reportHotState(config.get("instanceId", "deploy-" + strategyId), strategyId, loadedVersion, "",
            config.fingerprint(), "UP");

        String centreDir = env("QF_CENTRE_AERON_DIR", config.aeronDir() == null ? "" : config.aeronDir());
        centres = new CentreSubscriber(centreDir, this::onCentreFrame, this::onInstantCurve);
        log.info("[volrev] centre frames from Aeron stream {} in {}", AeronStreams.CENTRE_FRAME,
            centreDir.isBlank() ? "the default Aeron dir" : centreDir, QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
        Thread centreThread = daemon("qf-volrev-centre", this::centreLoop);
        Thread stateThread = daemon("qf-volrev-state", this::stateLoop);
        Thread stressThread = daemon("qf-volrev-stress", this::stressLoop);
        Thread strategyThread = new Thread(this::strategyLoop, "qf-volrev-strategy");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            running = false;
            try {
                strategyThread.join(5_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            writeState();
        }, "qf-volrev-shutdown"));
        // Windows: the session task cannot signal a console process; it leaves this file instead
        String stopFile = env("QF_STOP_FILE", "");
        if (!stopFile.isBlank()) StopRequest.watch(Path.of(stopFile), "volrev");
        centreThread.start();
        stateThread.start();
        stressThread.start();
        strategyThread.start();
        strategyThread.join();
        close();
    }

    // ------------------------------------------------------------------ threads

    private void strategyLoop() {
        long nextTimer = 0;
        long nextPublish = 0;
        long nextSnapshot = 0;
        while (running) {
            try {
                Runnable event = events.poll(TIMER_MS, TimeUnit.MILLISECONDS);
                while (event != null) {
                    event.run();
                    event = events.poll();
                }
                long now = System.currentTimeMillis();
                if (now >= nextTimer) {
                    nextTimer = now + TIMER_MS;
                    engine.onTimer(now);
                }
                if (now >= nextPublish) {
                    nextPublish = now + PUBLISH_MS;
                    publish(now);
                    latestControls.set(engine.controlStatus(now));
                }
                if (now >= nextSnapshot) {
                    nextSnapshot = now + SNAPSHOT_MS;
                    latestState.set(engine.snapshot());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                running = false;
            } catch (RuntimeException ex) {
                log.error("[volrev] strategy event failed", QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
            }
        }
        latestState.set(engine.snapshot());
    }

    /** Reads the centre stream; a frame a minute per chain, so a short sleep between polls costs nothing. */
    private void centreLoop() {
        while (running) {
            try {
                if (centres.poll() == 0) sleep(CENTRE_POLL_MS);
            } catch (RuntimeException ex) {
                log.error("[volrev] centre frame unreadable", QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
                sleep(CENTRE_POLL_MS);
            }
        }
    }

    /**
     * A frame of the centre service. Frames of other chains are ignored; a frame of another
     * algorithm is refused and alerted once, so a service and a strategy of different versions
     * never trade together.
     */
    private void onCentreFrame(CentreFrame frame) {
        String underlying = frame.chainId();
        if (!underlyings.contains(underlying)) return;
        if (!CentreFrame.SCHEME.equals(frame.scheme())) {
            if (schemeWarned.add(underlying + "|" + frame.scheme())) {
                alerts.add(new String[] {"VOLREV_CENTRE_SCHEME", underlying, "centre service runs "
                    + frame.scheme() + ", this strategy expects " + CentreFrame.SCHEME + ": frames refused"});
            }
            return;
        }
        long now = System.currentTimeMillis();
        SurfaceCenter.View view = frame.view();
        VolRevEngine.CentreUse use = new VolRevEngine.CentreUse(underlying, frame.adjustRevision(), frame.seq(),
            frame.publishedAt());
        events.add(() -> engine.onCentreFrame(underlying, view, use, now));
    }

    private void onInstantCurve(InstantCurveFrame frame) {
        if (!underlyings.contains(frame.chainId())) return;
        long now = System.currentTimeMillis();
        events.add(() -> engine.onInstantCurve(frame, now));
    }

    /**
     * Stress tests the desk asks for: a long poll of the control plane, so a request arrives at once.
     * The strategy thread computes it between two quotes (tens of option prices); this thread waits
     * and sends the result back.
     */
    private void stressLoop() {
        boolean failing = false;
        while (running) {
            try {
                String body = client.nextStressRequest();
                failing = false;
                if (body == null) continue;
                StressTest.Request request = JSON.readValue(body, StressTest.Request.class);
                CompletableFuture<StressTest.Result> result = new CompletableFuture<>();
                events.add(() -> {
                    try {
                        result.complete(engine.stress(request, System.currentTimeMillis()));
                    } catch (RuntimeException ex) {
                        result.completeExceptionally(ex);
                    }
                });
                client.sendStressResult(JSON.writeValueAsString(result.get(STRESS_WAIT_MS, TimeUnit.MILLISECONDS)));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                // once per outage: the control plane may be down for a while
                if (!failing) log.error("[volrev] stress request failed; retrying", QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
                failing = true;
                sleep(2_000);
            }
        }
    }

    private void stateLoop() {
        Path killFile = Path.of(config.localKillFile());
        long reconcileAt = System.currentTimeMillis() + RECONCILE_AFTER_MS;
        long nextConfig = 0;
        while (running) {
            long now = System.currentTimeMillis();
            try {
                if (Files.exists(killFile)) {
                    // positions are kept: the kill switch only stops the process's decisions
                    log.error("[volrev] local kill switch engaged: {}", killFile, QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
                    running = false;
                    break;
                }
                if (aeronGateway.aeronClosed()) {
                    // no order, update or fill moves any more; the session task starts the strategy
                    // again, and the start reconciles its state file against the venue
                    log.error("[volrev] the Aeron client is closed (the media driver stopped or timed it out): exiting", QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
                    System.exit(1);
                }
                if (reconcileAt > 0 && now >= reconcileAt) {
                    reconcileAt = 0;
                    reconcile();
                }
                if (now >= nextConfig) {
                    nextConfig = now + CONFIG_MS;
                    reloadConfig();
                    boolean active = "ACTIVE".equals(client.deploymentState().status());
                    boolean block = reconcileBlocked || !active;
                    events.add(() -> engine.blockOpens(block));
                    fetchLegControls();
                }
                reportLegControls();
                fetchAnchors(now);
                String[] alert;
                while ((alert = alerts.poll()) != null) sendAlert(alert);
                writeState();
            } catch (Exception ex) {
                log.error("[volrev] state refresh failed", QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
            }
            sleep(2_000);
        }
    }

    // ------------------------------------------------------------------ pieces

    /**
     * Quotes from a local CTP adapter over Aeron (190), or, when {@code QF_MD_URL} is set, from the
     * quote service this process logs in to itself (pc117, which has no adapter). Either way every
     * quote reaches the strategy thread through the event queue; nothing here blocks that thread.
     */
    private void subscribeMarketData(List<VolRevEngine.ChainSpec> specs) throws IOException {
        String quoteService = env("QF_MD_URL", "");
        if (!quoteService.isBlank()) {
            subscribeQuoteService(quoteService);
            return;
        }
        Set<String> prefixes = new HashSet<>();
        for (VolRevEngine.ChainSpec spec : specs) prefixes.add(spec.underlying());
        Aeron.Context context = new Aeron.Context();
        if (config.aeronDir() != null && !config.aeronDir().isBlank()) context.aeronDirectoryName(config.aeronDir());
        mdAeron = Aeron.connect(context);
        mdPort = new AeronVenueMarketDataPort(mdAeron, config.mdChannel(), config.mdStream());
        String venue = config.get("counterpartyId", "*");
        mdPort.subscribe(venue.isBlank() ? "*" : venue, "*", message -> onMarketData(message, prefixes));
    }

    /**
     * Subscribes every contract of the traded chains, as the quote cache lists them. The cache is
     * read for the list only: the service resends each contract's current state right after the
     * subscription, and that state is what the strategy starts from, as with the adapter.
     */
    private void subscribeQuoteService(String url) throws IOException {
        if (redis == null) {
            throw new IllegalStateException("QF_MD_URL needs QF_REDIS_HOST: the quote cache lists the chains' contracts");
        }
        List<String> contracts = new ArrayList<>(QuoteContracts.discover(redis, underlyings).keySet());
        quoteFeed = new QuoteCenterFeed(url, env("QF_MD_USER", ""), env("QF_MD_PWD", ""),
            new QuoteCenterFeed.Listener() {
                @Override
                public void onSnapshot() {
                    // the resent states arrive as quotes
                }

                @Override
                public void onQuote(QuoteCenterMessageParser.Parsed message) {
                    if (message.isMarketData()) offerQuote(message.instrumentId(), message.quote());
                }
            });
        quoteFeed.start(contracts);
        log.info("[volrev] quotes from the quote service {}: {} contracts of {}", url, contracts.size(), underlyings, QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
    }

    private void offerQuote(String id, OptionQuote quote) {
        double bid = quote.hasBid() ? quote.bid() : 0;
        double ask = quote.hasAsk() ? quote.ask() : 0;
        if (bid <= 0 && ask <= 0) return;
        referencePrices.put(id, reference(bid, ask));
        long now = System.currentTimeMillis();
        events.add(() -> engine.onQuote(id, bid, ask, now));
    }

    private void onMarketData(MarketDataEnvelope message, Set<String> prefixes) {
        String id = message.instrumentId();
        boolean ours = false;
        for (String prefix : prefixes) {
            if (id.startsWith(prefix)) {
                ours = true;
                break;
            }
        }
        if (!ours) return;
        double bid = level(message.bidPrices());
        double ask = level(message.askPrices());
        if (bid <= 0 && ask <= 0) return;
        referencePrices.put(id, reference(bid, ask));
        long now = System.currentTimeMillis();
        events.add(() -> engine.onQuote(id, bid, ask, now));
    }

    /** The mid of a two-sided quote, else its one side. */
    static double reference(double bid, double ask) {
        if (bid > 0 && ask > 0) return 0.5 * (bid + ask);
        return bid > 0 ? bid : ask;
    }

    private void publish(long now) {
        if (publisher == null) return;
        VolRevEngine.Totals totals = engine.groupTotals(now);
        Map<String, StrategyPnlPublisher.Position> positions = new LinkedHashMap<>();
        Map<String, Double> averages = engine.averagePrices();
        engine.positions().forEach((id, qty) ->
            positions.put(id, new StrategyPnlPublisher.Position(qty, averages.getOrDefault(id, 0.0))));
        long deploymentId = config.getLong("deploymentId", 0);
        publisher.publish(strategyId, config.get("accountId", ""), gateway.counterpartyId(), deploymentId, 0, 0,
            new StrategyPnlPublisher.Totals(0, totals.realized(), totals.unrealized(), totals.fees(),
                totals.pnl(), !totals.marked() ? MarkSource.NONE
                    : totals.offCurve() > 0 ? MarkSource.INSTANT_CURVE_AND_MID : MarkSource.INSTANT_CURVE),
            positions, gateway::exchangeFor);
    }

    /**
     * The venue must hold what the state file says; otherwise no new positions until someone looks.
     * Runs once, after the gateway's position book has loaded; only this chain's instruments count.
     */
    private void reconcile() {
        Map<String, Integer> booked = engine.positions();
        Map<String, Integer> venue = new HashMap<>();
        for (ControlPlaneClient.Position position : gateway.positions()) {
            if (booked.containsKey(position.instrumentId()) || engine.tracks(position.instrumentId())) {
                venue.merge(position.instrumentId(), position.netQty(), Integer::sum);
            }
        }
        venue.values().removeIf(qty -> qty == 0);
        if (!venue.equals(booked)) {
            reconcileBlocked = true;
            String message = "state file " + booked + " differs from the venue " + venue + "; new positions blocked";
            log.error("[volrev] {}", message, QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
            alerts.add(new String[] {"VOLREV_RECONCILE", "", message});
        }
    }

    private void reloadConfig() {
        String deploymentId = config.get("deploymentId", "");
        if (deploymentId.isBlank()) return;
        try {
            RunnerConfig next = DeploymentConfigLoader.load(Long.parseLong(deploymentId));
            if (next.version().equals(loadedVersion)) return;
            VolRevConfig parsed = VolRevConfig.parse(next.get("strategyConfigJson", "{}"));
            if (!parsed.chainsKey().equals(chainsKey)) {
                alerts.add(new String[] {"VOLREV_RESTART_REQUIRED", "", "version " + next.version()
                    + " changes volReversion.chains; restart the strategy to apply it"});
            }
            events.add(() -> engine.setConfig(parsed));
            loadedVersion = next.version();
            client.reportHotState(config.get("instanceId", "deploy-" + strategyId), strategyId, loadedVersion, "",
                next.fingerprint(), "UP");
            log.info("[volrev] hot-loaded version={}", loadedVersion, QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
        } catch (Exception ex) {
            log.error("[volrev] config reload failed; keeping version {}", loadedVersion, QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
        }
    }

    /**
     * The controls in force. The database is the source: any revision other than the one last
     * fetched is handed over, so a rebuilt control plane that starts again from 1 still applies.
     * Unreachable: the strategy keeps what it has (never falls back to the defaults).
     */
    private void fetchLegControls() {
        try {
            LegControl.Controls next = LegControl.Controls.parse(JSON.readTree(client.legControls()));
            if (next.revision() == fetchedControlRevision) return;
            fetchedControlRevision = next.revision();
            events.add(() -> engine.onLegControls(next));
            log.info("[volrev] leg controls revision {} fetched: {}", next.revision(), next.byInstrument().keySet(), QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
        } catch (Exception ex) {
            log.error("[volrev] leg controls not fetched; keeping revision {}", fetchedControlRevision, QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
        }
    }

    /** Which revision was fetched and applied, what was rejected, and the status of every shown contract. */
    private void reportLegControls() throws Exception {
        VolRevEngine.ControlStatus status = latestControls.get();
        if (status == null) return;
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("strategyId", strategyId);
        receipt.put("orsId", config.orsId());
        List<String> chains = new ArrayList<>();
        chains.addAll(underlyings);
        receipt.put("chains", chains);
        // the strategy thread may not have taken the newest fetch yet: never report applied ahead of fetched
        receipt.put("fetchedRevision", Math.max(fetchedControlRevision, status.appliedRevision()));
        receipt.put("appliedRevision", status.appliedRevision());
        receipt.put("rejected", status.rejected());
        receipt.put("legs", status.legs());
        // the centre adjustment each chain is priced with: the control plane's STRATEGY_APPLIED receipt
        List<Map<String, Object>> centres = new ArrayList<>();
        for (VolRevEngine.CentreUse use : status.centres()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chainId", use.underlying());
            item.put("adjustRevision", use.adjustRevision());
            item.put("frameSeq", use.frameSeq());
            item.put("frameTime", use.frameTimeMs());
            centres.add(item);
        }
        receipt.put("centres", centres);
        // period PnL per chain: on the instant C curve, and at quote mids for comparison
        List<Map<String, Object>> pnl = new ArrayList<>();
        status.pnl().forEach((chain, totals) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chainId", chain);
            var shown = status.legs().stream().filter(leg -> chain.equals(leg.underlying())).toList();
            item.put("accountId", config.get("accountId", ""));
            item.put("legCount", shown.size());
            long available = shown.stream().filter(leg -> "ACTIVE".equals(leg.mode())
                && (leg.block() == null || leg.block().isBlank())).count();
            item.put("quoting", available);
            item.put("quoteState", shown.isEmpty() ? "EMPTY" : available > 0 ? "ACTIVE"
                : shown.stream().allMatch(leg -> "CLOSE_ONLY".equals(leg.mode())) ? "CLOSE_ONLY" : "BLOCKED");
            item.put("pnl", totals.pnl());
            item.put("pnlMid", totals.pnlMid());
            item.put("realized", totals.realized());
            item.put("fees", totals.fees());
            item.put("marked", totals.marked());
            item.put("offCurve", totals.offCurve());
            pnl.add(item);
        });
        receipt.put("pnl", pnl);
        var batch = fillIvs.stream().limit(256).toList();
        receipt.put("fills", batch);
        if (!client.ackLegControls(JSON.writeValueAsString(receipt))) return;
        // Remove only the acknowledged prefix. Retry is idempotent.
        for (int i = 0; i < batch.size(); i++) fillIvs.poll();
    }

    /** Once per trading day and chain: the futures' previous settlement price from the depth snapshot. */
    private void fetchAnchors(long now) {
        LocalDate today = clock.tradingDayOf(VolRevEngine.local(now));
        if (today == null) return;
        int todayKey = Integer.parseInt(today.format(DateTimeFormatter.BASIC_ISO_DATE));
        for (String underlying : underlyings) {
            if (today.equals(anchored.get(underlying))) continue;
            Long tried = anchorTriedAt.get(underlying);
            if (tried != null && now - tried < ANCHOR_RETRY_MS) continue;
            anchorTriedAt.put(underlying, now);
            if (redis == null) {
                if (tried == null) {
                    alerts.add(new String[] {"VOLREV_NO_POOL", underlying,
                        "QF_REDIS_HOST is not set: no previous settlement price, no new positions"});
                }
                continue;
            }
            try {
                List<String> values = redis.mget(List.of(underlying)).values();
                RedisRecordParser.Settlement settlement = values.isEmpty() || values.get(0) == null ? null
                    : RedisRecordParser.settlement(values.get(0));
                if (settlement == null || settlement.tradingDay() != todayKey) continue;
                double s0 = settlement.preSettlement();
                anchored.put(underlying, today);
                events.add(() -> engine.onPoolAnchor(underlying, today, s0));
                log.info("[volrev] {} pool anchor {} for {}", underlying, s0, today, QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
            } catch (Exception ex) {
                log.error("[volrev] previous settlement of {} unavailable", underlying, QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
            }
        }
    }

    private void sendAlert(String[] alert) {
        String instrument = alert[1] == null || alert[1].isBlank() ? underlyings.get(0) : alert[1];
        log.warn("[volrev] alert {} {} {}", alert[0], instrument, alert[2], QuantLinkLog.event("fin.runner.system.vol_rev_runner"));
        try {
            client.alert(new OrderIntent(strategyId, instrument, Side.BUY, 0, 1, true, TimeInForce.DAY),
                alert[0] + ": " + alert[2]);
        } catch (Exception ex) {
            log.error("[volrev] alert not delivered: {} {}", alert[0], alert[2], QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
        }
    }

    private VolRevEngine.State loadState() throws Exception {
        if (!Files.exists(stateFile)) return null;
        return JSON.readValue(stateFile.toFile(), VolRevEngine.State.class);
    }

    private synchronized void writeState() {
        VolRevEngine.State state = latestState.getAndSet(null);
        if (state == null) return;
        try {
            Files.createDirectories(stateFile.getParent());
            Path tmp = stateFile.resolveSibling(stateFile.getFileName() + ".tmp");
            JSON.writeValue(tmp.toFile(), state);
            Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ex) {
            log.error("[volrev] state file not written", QuantLinkLog.event("fin.runner.system.vol_rev_runner"), ex);
        }
    }

    private void close() {
        try {
            if (quoteFeed != null) quoteFeed.close();
            if (mdPort != null) mdPort.close();
            if (mdAeron != null) mdAeron.close();
        } catch (Exception ignored) {
            // shutting down
        }
        if (publisher != null) publisher.close();
        if (centres != null) centres.close();
        if (redis != null) redis.close();
        gateway.close();
    }

    // ------------------------------------------------------------------ startup facts

    /** Trading days from three months back to a month past the latest expiry the chains can have. */
    private List<LocalDate> calendar(VolRevConfig volConfig, List<Map<String, Object>> instruments) throws Exception {
        YearMonth from = YearMonth.now().minusMonths(3);
        YearMonth to = YearMonth.now().plusMonths(1);
        for (VolRevConfig.Chain chain : volConfig.chains()) {
            YearMonth delivery = OptionExpiry.deliveryMonth(chain.underlying());
            if (delivery.isAfter(to)) to = delivery;
        }
        TreeSet<LocalDate> days = new TreeSet<>();
        for (YearMonth month = from; !month.isAfter(to); month = month.plusMonths(1)) {
            Map<String, Object> body = client.calendarMonth(month.getYear(), month.getMonthValue());
            if (body.get("days") instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> day && Boolean.TRUE.equals(day.get("trading"))) {
                        days.add(LocalDate.parse(String.valueOf(day.get("date"))));
                    }
                }
            }
        }
        if (days.isEmpty()) throw new IllegalStateException("trading calendar is empty");
        return new ArrayList<>(days);
    }

    /** The session clock's rows as trading phases; a product without any is a configuration error. */
    static List<TradingSessions.Phase> phases(List<Map<String, Object>> rows) {
        List<TradingSessions.Phase> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object tradable = row.get("tradable");
            out.add(new TradingSessions.Phase(String.valueOf(row.getOrDefault("type", "")),
                LocalTime.parse(String.valueOf(row.get("start"))), LocalTime.parse(String.valueOf(row.get("end"))),
                tradable == null || Boolean.parseBoolean(String.valueOf(tradable))));
        }
        return out;
    }

    private static VolRevEngine.ChainSpec spec(String underlying, List<Map<String, Object>> instruments,
                                               List<LocalDate> days, List<TradingSessions.Phase> phases) {
        Map<String, Object> futures = null;
        double optionTick = Double.NaN;
        double optionMultiplier = Double.NaN;
        LocalDate optionExpiry = null;
        for (Map<String, Object> row : instruments) {
            String id = String.valueOf(row.get("id"));
            if (id.equals(underlying)) {
                futures = row;
                continue;
            }
            if (VolRevEngine.optionTerm(id, underlying) == null) continue;
            double tick = number(row.get("tick_size"));
            if (tick > 0) optionTick = Double.isNaN(optionTick) ? tick : Math.min(optionTick, tick);
            double multiplier = number(row.get("multiplier"));
            if (multiplier > 0) optionMultiplier = multiplier;
            int expiry = (int) number(row.get("expiry"));
            if (expiry > 19_000_000) {
                optionExpiry = LocalDate.parse(String.valueOf(expiry), DateTimeFormatter.BASIC_ISO_DATE);
            }
        }
        if (futures == null) throw new IllegalStateException("instruments table has no futures " + underlying);
        if (!(optionTick > 0)) {
            throw new IllegalStateException("instruments table has no option tick_size for " + underlying
                + " (seed an option row, tools/db/seed-option-tick.sql)");
        }
        double futuresMultiplier = number(futures.get("multiplier"));
        if (!(futuresMultiplier > 0)) throw new IllegalStateException("no multiplier for " + underlying);
        if (!(optionMultiplier > 0)) optionMultiplier = futuresMultiplier;
        String exchange = String.valueOf(futures.get("exchange")).toUpperCase(Locale.ROOT);
        if (optionExpiry == null) {
            if (!"SHFE".equals(exchange) && !"INE".equals(exchange)) {
                throw new IllegalStateException("no option expiry for " + underlying + " on " + exchange
                    + ": set instruments.expiry of its options");
            }
            optionExpiry = OptionExpiry.shfe(OptionExpiry.deliveryMonth(underlying), days);
        }
        String product = String.valueOf(futures.getOrDefault("product", "")).toLowerCase(Locale.ROOT);
        if (product.isBlank()) product = underlying.replaceAll("\\d", "").toLowerCase(Locale.ROOT);
        return new VolRevEngine.ChainSpec(underlying, product, optionExpiry, optionTick, optionMultiplier,
            futuresMultiplier, phases);
    }

    private static double number(Object value) {
        if (value instanceof Number number) return number.doubleValue();
        if (value == null) return Double.NaN;
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    private static double level(double[] prices) {
        if (prices == null || prices.length == 0) return 0;
        double value = prices[0];
        return Double.isFinite(value) && value > 0 && value < 1e12 ? value : 0;
    }

    private static Thread daemon(String name, Runnable body) {
        Thread thread = new Thread(body, name);
        thread.setDaemon(true);
        return thread;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.max(1, millis));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) value = System.getProperty(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
