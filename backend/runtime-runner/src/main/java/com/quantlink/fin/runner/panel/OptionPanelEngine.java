package com.quantlink.fin.runner.panel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.CenterBand;
import com.quantlink.fin.runner.centre.CentreAdjustment;
import com.quantlink.fin.runner.centre.CentreAdjustments;
import com.quantlink.fin.runner.centre.CentreFrame;
import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.quantlink.fin.runtime.panel.center.CenterTrack;
import com.quantlink.fin.runtime.panel.center.IvPrior;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.runtime.panel.fit.FitConfig;
import com.quantlink.fin.runtime.panel.fit.InstantCurve;
import com.quantlink.fin.runtime.panel.fit.SmilePoint;
import com.quantlink.fin.runtime.panel.fit.SmilePoints;
import com.quantlink.fin.runtime.panel.fit.SviFit;

import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.OptionQuoteBook;
import com.quantlink.fin.runtime.panel.TradingSessions;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

/**
 * Quoted state of every chain behind the option panel: what each contract
 * quotes, the vols that follow from it, and what is wrong with the feed.
 *
 * <p>The first state of every contract comes from the Redis snapshot; after
 * that only the quote center's pushes change anything. A push is applied
 * unless it is older than what is already stored, so the quote center's cached
 * states, sent right after a subscription, cannot replace a newer snapshot.
 * A state that belongs to an earlier trading day than the chain's book is
 * never applied: it is a leftover, not the market now.</p>
 *
 * <p>Vols are solved only when a quoted price moves: a changed futures mid
 * revalues the whole chain, a changed option bid or ask revalues that option.
 * A push that only moves lots, volume or open interest refreshes those fields
 * and leaves the vols alone. Nothing here filters, weights or fits a quote.</p>
 *
 * <p>All methods are synchronized: the feed thread applies pushes while the
 * publishing thread takes snapshots. The quote centre is the exception: it
 * runs on its own thread through {@link #runCenter}, takes the engine's lock
 * only to read the book and to hand over its result, and fits outside it, so
 * neither a slow publish nor a burst of quotes moves its minute.</p>
 */
public final class OptionPanelEngine implements CentreAdjustments.Target {
    private static final Logger log = LoggerFactory.getLogger(OptionPanelEngine.class);

    public static final String FEED_DISCONNECTED = "FEED_DISCONNECTED";
    public static final String REDIS_BOOTSTRAP_FAILED = "REDIS_BOOTSTRAP_FAILED";
    public static final String FUTURES_FEED_LOST = "FUTURES_FEED_LOST";

    /** Where a state came from. */
    public enum Source { REDIS, SNAPSHOT, LIVE }

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * One chain.
     *
     * @param terms      options by instrument id, in display order
     * @param expiryDate last trading day of the options, 15:00
     * @param phases     trading phases of the product
     * @param feedLossMs silence of the futures that counts as a lost feed
     */
    /**
     * One chain to show.
     *
     * @param optionTick the options' minimum price change from the instrument
     *                   master, NaN when it has none; the centre's band needs it,
     *                   so a chain without one shows no centre
     */
    public record ChainSpec(String underlyingId, Map<String, OptionPanelModel.Terms> terms,
                            LocalDate expiryDate, List<TradingSessions.Phase> phases,
                            long feedLossMs, double optionTick) {
    }

    /** Something wrong with the data the panel shows. */
    public record Alarm(String code, String chainId, Long sinceMs, Long silentMs, String detail) {
    }

    private final OptionPanelModel model;
    private final double rate;
    private final Map<String, Chain> chains = new LinkedHashMap<>();
    private final Map<String, Chain> byInstrument = new HashMap<>();
    private final Set<LocalDate> tradingDays;
    /** The calendar in order; a day's index is its ordinal on the centre's session clock. */
    private final List<LocalDate> calendar;
    private final long startedAt;
    private final long fitIntervalMs;
    private final CenterStore centerStore;
    private final CentreMode centreMode;
    /** The centre runs on the research's 60 s frame grid. */
    static final long CENTER_FRAME_MS = 60_000;
    /** A futures mid older than this at a grid point leaves the frame without data ({@code max_f_age}). */
    static final long CENTER_MAX_FORWARD_AGE_MS = 60_000;
    /** The centre's state is written once per band block, not every frame. */
    static final long CENTER_SAVE_MS = 300_000;
    /**
     * At most this many missed minutes are made up in one run. A longer stall
     * leaves the older minutes out; the EMA still decays over the whole gap,
     * because its step is the time since the last frame.
     */
    static final int CENTER_CATCH_UP_MAX = 120;
    /**
     * Serializes the centre's own work: its frames, saves and restores. Every
     * {@link CenterTrack} is touched only under this lock, and the engine's lock
     * is never held while a centre fits.
     */
    private final Object centerLock = new Object();
    /**
     * Fitting is CPU work under the ingest lock, so a publish cycle only spends
     * a bounded slice on it: the rest of the chains are picked up next cycle,
     * which costs at most a couple of seconds on a twenty product screen.
     */
    private static final int MAX_FITS_PER_SNAPSHOT = 4;
    /** A curve every three seconds is faster than a market maker changes shape. */
    static final long DEFAULT_FIT_INTERVAL_MS = 3_000;
    /** An unchanged instant curve is published again this often: its readers tell quiet from dead. */
    static final long INSTANT_REPEAT_MS = 5_000;

    private long version;
    private boolean dirty = true;
    private List<Alarm> lastAlarms = List.of();
    private QuoteCenterFeed.State feedState = QuoteCenterFeed.State.CONNECTING;
    private String feedError = "";
    private int feedSessions;
    private long feedDownSince;
    private String bootstrapError = "";
    private long bootstrapAt;
    private long bootstrapMillis;
    private boolean rebootstrapRequested;
    private long solvedRows;
    private long chainValuations;

    /**
     * Where the chains' centres come from (docs/architecture/33 §4). Exactly one
     * process per machine computes them, the centre service; every display panel
     * receives its frames.
     */
    public enum CentreMode {
        /** runs the centre on its own minute grid; the centre service, replays and warm-ups */
        COMPUTE,
        /** shows the frames {@link #onCentreFrame} hands in; the display panel */
        RECEIVE
    }

    /** A received centre older than this is shown as stale: the service missed two minutes. */
    static final long CENTRE_STALE_MS = 180_000;

    public OptionPanelEngine(List<ChainSpec> specs, double rate, Set<LocalDate> tradingDays,
                             long startedAt) {
        this(specs, rate, tradingDays, startedAt, DEFAULT_FIT_INTERVAL_MS, CenterStore.none());
    }

    public OptionPanelEngine(List<ChainSpec> specs, double rate, Set<LocalDate> tradingDays,
                             long startedAt, long fitIntervalMs, CenterStore centerStore) {
        this(specs, rate, tradingDays, startedAt, fitIntervalMs, centerStore, CentreMode.COMPUTE);
    }

    /**
     * @param fitIntervalMs how often one chain's curve may be refitted; the fit
     *                      is deliberately slower than the quote stream, because
     *                      twenty chains refitted on every tick would trade CPU
     *                      for a curve nobody can read
     * @param centerStore   where each chain's centre survives a restart
     */
    public OptionPanelEngine(List<ChainSpec> specs, double rate, Set<LocalDate> tradingDays,
                             long startedAt, long fitIntervalMs, CenterStore centerStore,
                             CentreMode centreMode) {
        this.centreMode = centreMode;
        this.model = new OptionPanelModel(rate);
        this.rate = rate;
        this.fitIntervalMs = Math.max(0, fitIntervalMs);
        this.tradingDays = Set.copyOf(tradingDays);
        List<LocalDate> sorted = new ArrayList<>(tradingDays);
        Collections.sort(sorted);
        this.calendar = List.copyOf(sorted);
        this.startedAt = startedAt;
        this.centerStore = centerStore;
        IvPrior prior = IvPrior.bundled();
        for (ChainSpec spec : specs) {
            Chain chain = new Chain(spec);
            chain.strikes = spec.terms().values().stream().map(OptionPanelModel.Terms::strike).distinct().sorted().toList();
            if (centreMode == CentreMode.COMPUTE) openCenter(chain, prior);
            if (chains.put(spec.underlyingId(), chain) != null) {
                throw new IllegalArgumentException("chain listed twice: " + spec.underlyingId());
            }
            byInstrument.put(spec.underlyingId(), chain);
            for (Map.Entry<String, OptionPanelModel.Terms> entry : spec.terms().entrySet()) {
                if (!entry.getKey().equals(entry.getValue().instrumentId())) {
                    throw new IllegalArgumentException("terms keyed by another id: " + entry.getKey());
                }
                if (byInstrument.put(entry.getKey(), chain) != null) {
                    throw new IllegalArgumentException("contract in two chains: " + entry.getKey());
                }
            }
        }
    }

    private final class Chain {
        final ChainSpec spec;
        final TradingSessions sessions;
        final Map<String, OptionPanelModel.Row> rows = new HashMap<>();
        /** Contracts whose latest known state came from the Redis snapshot. */
        final Set<String> fromRedis = new HashSet<>();
        /**
         * The futures mid at the moment each option's current quote arrived.
         * The centre values a quote against this forward, as the research does
         * (each L1 row against its own F): a wing quote that has not ticked for
         * minutes is the price of an older forward, and solving it against the
         * current one would bend the wing by however far the futures moved.
         * Kept in the order the contracts first quoted in the session, as the
         * research's frame keeps its rows: when a strike's call and put merge,
         * the merged point takes its log-moneyness from the first of them.
         */
        final Map<String, Double> quoteForwards = new LinkedHashMap<>();
        OptionQuoteBook book;
        /** Years to expiry the current vols were solved with. */
        double years;
        /** Local clock of the last futures message of the feed. */
        long lastReceiveAt = Long.MIN_VALUE;
        long lostSince;
        /** When a price last changed; a curve is only refitted for a changed chain. */
        long quotesChangedAt;
        long lastFitAt;
        InstantCurve.Result fit;
        SviFit.Svi fitPrevious;
        /** {@link CentreMode#COMPUTE}: the fit last published to the strategies, and when. */
        long instantSentFit = -1;
        long instantSentAt;
        /** The chain's centre, null when the research has none for its product ({@link #centerError}). */
        CenterTrack center;
        String centerError = "";
        /** Grid time of the last centre frame handled, epoch ms; none yet in this process. */
        long centerFrameAt = Long.MIN_VALUE;
        /** The centre's thin-gate reference after its last frame, for the display fit and the snapshot. */
        double centerSpreadRef = Double.NaN;
        /** What the centre showed after its last frame with data. */
        SurfaceCenter.View centerView;
        /** The last centre frame's own curve; not published, read by the replay checks. */
        CenterTrack.Outcome centerOutcome;
        /** {@link CentreMode#RECEIVE}: the centre service's latest frame and when it arrived. */
        CentreFrame received;
        long receivedAt;
        /** {@link CentreMode#COMPUTE}: the manual adjustment held for this chain (33 §5), or null. */
        CentreAdjustment adjustment;
        /** The revision whose expiry was already reported. */
        long expiryReported;
        /** Every strike of the chain, for the adjustment's interpolation. */
        List<Double> strikes;
        long centerSavedBlock = Long.MIN_VALUE;
        // How the quote center's cached states compared with the Redis snapshot
        int kept;
        int newer;
        int same;
        int onlyFeed;

        Chain(ChainSpec spec) {
            this.spec = spec;
            this.sessions = new TradingSessions(spec.phases(), tradingDays);
        }
    }

    /**
     * Applies the Redis snapshot: the first state of every contract, or a
     * top-up after the feed reconnected or a chain rolled to a new trading day.
     * A record older than what is stored is ignored.
     */
    public synchronized void onBootstrap(Map<String, OptionQuote> records, long millis, long nowMs) {
        bootstrapAt = nowMs;
        bootstrapMillis = millis;
        bootstrapError = "";
        for (Chain chain : chains.values()) {
            chain.kept = 0;
            chain.newer = 0;
            chain.same = 0;
            chain.onlyFeed = 0;
            chain.fromRedis.clear();
        }
        // the futures first: its trading day opens the chain's book
        List<String> order = new ArrayList<>(records.keySet());
        order.sort(Comparator.comparingInt(id -> chains.containsKey(id) ? 0 : 1));
        for (String instrumentId : order) {
            Chain chain = byInstrument.get(instrumentId);
            if (chain != null) apply(chain, instrumentId, records.get(instrumentId), Source.REDIS, nowMs);
        }
        dirty = true;
    }

    /** The Redis snapshot could not be read; the panel keeps what it has. */
    public synchronized void onBootstrapFailure(String error, long nowMs) {
        bootstrapError = error;
        dirty = true;
    }

    /** Applies one push of the quote center. */
    public synchronized void onQuote(String instrumentId, OptionQuote quote, boolean snapshot, long nowMs) {
        Chain chain = byInstrument.get(instrumentId);
        if (chain == null) return;
        apply(chain, instrumentId, quote, snapshot ? Source.SNAPSHOT : Source.LIVE, nowMs);
    }

    public synchronized void onFeed(QuoteCenterFeed.State state, String error, int sessions, long nowMs) {
        boolean changed = state != feedState || !error.equals(feedError) || sessions != feedSessions;
        if (state != QuoteCenterFeed.State.UP && feedState == QuoteCenterFeed.State.UP) {
            feedDownSince = nowMs;
        }
        if (state == QuoteCenterFeed.State.UP) feedDownSince = 0;
        feedState = state;
        feedError = error;
        feedSessions = sessions;
        if (changed) dirty = true;
    }

    /** True once per chain that rolled to a new trading day and needs a Redis snapshot. */
    public synchronized boolean takeRebootstrapRequest() {
        boolean requested = rebootstrapRequested;
        rebootstrapRequested = false;
        return requested;
    }

    public synchronized long version() {
        return version;
    }

    public synchronized boolean hasChanges() {
        return dirty;
    }

    public synchronized OptionQuote quote(String instrumentId) {
        Chain chain = byInstrument.get(instrumentId);
        return chain == null || chain.book == null ? null : chain.book.quote(instrumentId);
    }

    /** Option rows valued so far. */
    public synchronized long solvedRows() {
        return solvedRows;
    }

    /** Full-chain revaluations so far. */
    public synchronized long chainValuations() {
        return chainValuations;
    }

    /**
     * One self-contained snapshot per chain, ready to publish. The version
     * moves only when something shown changed since the previous snapshot.
     */
    public synchronized List<Map<String, Object>> snapshot(long nowMs) {
        List<Alarm> alarms = alarms(nowMs);
        if (!alarms.equals(lastAlarms)) {
            lastAlarms = alarms;
            dirty = true;
        }
        if (dirty) {
            version++;
            dirty = false;
        }
        refitDue(nowMs);
        ZonedDateTime now = at(nowMs);
        List<Map<String, Object>> out = new ArrayList<>(chains.size());
        for (Chain chain : chains.values()) {
            out.add(chainMap(chain, nowMs, now, alarms));
        }
        return out;
    }

    /**
     * Opens the chain's centre and restores its persisted state. A product the
     * research has no sessions or no IV prior for gets no centre; the reason is
     * published with every snapshot instead of a made-up band.
     */
    private void openCenter(Chain chain, IvPrior prior) {
        String product = productOf(chain.spec.underlyingId());
        if (!(chain.spec.optionTick() > 0)) {
            chain.centerError = "no option price tick for " + chain.spec.underlyingId()
                + " (instruments.tick_size of its options)";
            return;
        }
        try {
            chain.center = new CenterTrack(product, prior);
        } catch (IllegalArgumentException ex) {
            chain.centerError = ex.getMessage();
            return;
        }
        CenterTrack.State state = centerStore.load(chain.spec.underlyingId());
        if (state != null && !chain.center.restore(state, this::ordinal)) {
            log.warn("[panel] centre of {} not restored: its last update is outside the trading calendar; reseeding", chain.spec.underlyingId(), QuantLinkLog.event("fin.runner.system.option_panel_engine"));
        }
        chain.centerSpreadRef = chain.center.spreadRef();
    }

    /** The curve the centre took from its last minute frame of {@code chainId}, null before any. */
    synchronized CenterTrack.Outcome centerOutcome(String chainId) {
        Chain chain = chains.get(chainId);
        return chain == null ? null : chain.centerOutcome;
    }

    /**
     * {@link CentreMode#RECEIVE}: the centre service's frame of one of this panel's
     * chains. A frame of another algorithm is not shown: its band means something else.
     */
    public synchronized void onCentreFrame(CentreFrame frame, long nowMs) {
        if (centreMode != CentreMode.RECEIVE) return;
        Chain chain = chains.get(frame.chainId());
        if (chain == null) return;
        if (!CentreFrame.SCHEME.equals(frame.scheme())) {
            chain.received = new CentreFrame(frame.chainId(), frame.product(), frame.scheme(),
                CentreFrame.Status.UNSUPPORTED, frame.seq(), frame.publishedAt(), null, 0,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN, frame.optionTick(),
                "centre service runs " + frame.scheme() + ", this panel expects " + CentreFrame.SCHEME);
        } else {
            chain.received = frame;
        }
        chain.receivedAt = nowMs;
        chain.centerView = chain.received.view();
        chain.centerSpreadRef = chain.received.spreadRef();
        dirty = true;
    }

    /**
     * {@link CentreMode#COMPUTE}: every chain's centre as the frame the centre service
     * publishes, one per chain, also when nothing moved, so a reader that starts late
     * has the centre within a minute.
     */
    public synchronized List<CentreFrame> centreFrames(long nowMs, long seq) {
        if (centreMode != CentreMode.COMPUTE) return List.of();
        List<CentreFrame> out = new ArrayList<>(chains.size());
        for (Chain chain : chains.values()) out.add(frameOf(chain, nowMs, seq));
        return out;
    }

    /**
     * {@link CentreMode#COMPUTE}: refits the chains that are due and returns the instant curves to
     * publish: every new fit, and an unchanged one again every {@link #INSTANT_REPEAT_MS}. The
     * strategies mark their options with them (33 §4.5). A chain whose last fit gave no curve is
     * published without one, so nobody keeps pricing with the curve before it.
     */
    public synchronized List<InstantCurveFrame> instantCurves(long nowMs, long seq) {
        if (centreMode != CentreMode.COMPUTE) return List.of();
        refitDue(nowMs);
        List<InstantCurveFrame> out = new ArrayList<>();
        for (Chain chain : chains.values()) {
            if (chain.book == null) continue;
            if (chain.lastFitAt == chain.instantSentFit && nowMs - chain.instantSentAt < INSTANT_REPEAT_MS) continue;
            chain.instantSentFit = chain.lastFitAt;
            chain.instantSentAt = nowMs;
            InstantCurve.Result fit = chain.fit;
            double[] iv = fit != null && fit.valid() ? fit.instant() : new double[0];
            out.add(new InstantCurveFrame(chain.spec.underlyingId(), seq, nowMs, chain.lastFitAt, forward(chain),
                chain.years, rate, iv));
        }
        return out;
    }

    /**
     * {@link CentreMode#COMPUTE}: holds {@code adjustment} for its chain when it is newer than
     * the one held. @return true when adopted: the caller republishes at once (33 §5.2)
     */
    @Override
    public synchronized boolean setAdjustment(CentreAdjustment adjustment) {
        if (centreMode != CentreMode.COMPUTE) return false;
        Chain chain = chains.get(adjustment.chainId());
        if (chain == null) return false;
        if (chain.adjustment != null && chain.adjustment.revision() >= adjustment.revision()) return false;
        chain.adjustment = adjustment;
        return true;
    }

    /** The adjustment revision held for {@code chainId}; 0 when none. */
    @Override
    public synchronized long adjustRevision(String chainId) {
        Chain chain = chains.get(chainId);
        return chain == null || chain.adjustment == null ? 0 : chain.adjustment.revision();
    }

    /** Chains of this engine, by the centre service's chain id. */
    @Override
    public synchronized List<String> chainIds() {
        return List.copyOf(chains.keySet());
    }

    /**
     * Adjustments that went out of force since the last call, as {@code chainId → revision}:
     * the centre service reports each once.
     */
    @Override
    public synchronized Map<String, Long> newlyExpiredAdjustments() {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Chain chain : chains.values()) {
            CentreAdjustment adjustment = chain.adjustment;
            SurfaceCenter.View view = chain.centerView;
            if (adjustment == null || view == null || adjustment.inForce(view.tradingDay())) continue;
            if (chain.expiryReported == adjustment.revision()) continue;
            chain.expiryReported = adjustment.revision();
            out.put(chain.spec.underlyingId(), adjustment.revision());
        }
        return out;
    }

    /**
     * The centre as readers get it: in {@link CentreMode#COMPUTE} the fitted view with the manual
     * adjustment in force beside it (the EWMA inside never sees it), in RECEIVE the service's view.
     */
    private static SurfaceCenter.View publishedView(Chain chain) {
        SurfaceCenter.View raw = chain.centerView;
        CentreAdjustment adjustment = chain.adjustment;
        if (raw == null || adjustment == null || !adjustment.inForce(raw.tradingDay())) return raw;
        return adjustment.apply(raw, chain.strikes);
    }

    private static CentreFrame frameOf(Chain chain, long nowMs, long seq) {
        String chainId = chain.spec.underlyingId();
        if (chain.center == null) {
            return new CentreFrame(chainId, productOf(chainId), CentreFrame.SCHEME, CentreFrame.Status.UNSUPPORTED,
                seq, nowMs, null, 0, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                chain.spec.optionTick(), chain.centerError);
        }
        SurfaceCenter center = chain.center.center();
        SurfaceCenter.View view = publishedView(chain);
        CentreAdjustment adjustment = chain.adjustment;
        // a version held before the first view is in force too: the first frame carries it
        long adjustRevision = adjustment != null && (chain.centerView == null || adjustment.inForce(
            chain.centerView.tradingDay())) ? adjustment.revision() : 0;
        return new CentreFrame(chainId, chain.center.product(), CentreFrame.SCHEME, CentreFrame.statusOf(view),
            seq, nowMs, view, adjustRevision, center.sessions().halfLifeSeconds(),
            center.floorLag(), center.floorLoo(), chain.centerSpreadRef, chain.spec.optionTick(), "");
    }

    /** Writes every chain's centre; called when the engine is replaced or the process stops. */
    public void saveCenters() {
        synchronized (centerLock) {
            for (Chain chain : chains.values()) {
                if (chain.center != null) centerStore.save(chain.spec.underlyingId(), chain.center.state());
            }
        }
    }

    /** {@code ag2702} -> {@code ag}: the letters the research keys products by. */
    static String productOf(String underlyingId) {
        int end = 0;
        while (end < underlyingId.length() && Character.isLetter(underlyingId.charAt(end))) end++;
        return underlyingId.substring(0, end).toLowerCase(Locale.ROOT);
    }

    /** Index of {@code day} in the trading calendar, -1 when the calendar does not list it. */
    private int ordinal(LocalDate day) {
        if (day == null) return -1;
        int index = Collections.binarySearch(calendar, day);
        return index >= 0 ? index : -1;
    }

    /**
     * Runs the centre's frames that are due at {@code nowMs}: the current grid
     * minute of every chain, and the minutes since its last frame that a stall
     * of this thread skipped. Called by the centre's own thread at each minute
     * boundary; the replay and the tests call it directly.
     *
     * <p>The research builds its centre from one frame per minute of the
     * product's sessions; the half-life, the five-minute band blocks and the
     * per-bucket sample counts are all calibrated on that cadence, so the
     * centre does not follow the faster display fit.</p>
     *
     * <p>A skipped minute is made up from the quotes as they are now: the book
     * keeps only the latest state, so that is all there is. Each made-up minute
     * is its own frame at its own grid time, so the band's sample counts and
     * blocks come out as if the thread had not stalled. Minutes before this
     * process started are not made up.</p>
     */
    public void runCenter(long nowMs) {
        if (centreMode != CentreMode.COMPUTE) return;
        synchronized (centerLock) {
            List<CenterJob> jobs;
            synchronized (this) {
                jobs = centerJobs(nowMs);
            }
            for (CenterJob job : jobs) {
                Chain chain = job.chain();
                CenterTrack.Outcome last = null;
                SurfaceCenter.View view = null;
                for (CenterMinute minute : job.minutes()) {
                    last = chain.center.frame(minute.local(), minute.gridMs(), minute.day(),
                        minute.ordinal(), minute.tau(), job.forward(), job.points());
                    if (last.view() != null) view = last.view();
                }
                double spreadRef = chain.center.spreadRef();
                synchronized (this) {
                    chain.centerOutcome = last;
                    chain.centerSpreadRef = spreadRef;
                    if (view != null) {
                        chain.centerView = view;
                        dirty = true;
                    }
                }
                long block = Math.floorDiv(job.minutes().get(job.minutes().size() - 1).gridMs(), CENTER_SAVE_MS);
                if (block != chain.centerSavedBlock) {
                    chain.centerSavedBlock = block;
                    centerStore.save(chain.spec.underlyingId(), chain.center.state());
                }
            }
        }
    }

    /** One chain's due minutes and the points they are all built from. */
    private record CenterJob(Chain chain, List<CenterMinute> minutes, double forward, List<SmilePoint> points) {
    }

    private record CenterMinute(LocalDateTime local, long gridMs, LocalDate day, int ordinal, double tau) {
    }

    /** Under the engine's lock: which minutes are due, and the book's points as they are now. */
    private List<CenterJob> centerJobs(long nowMs) {
        long gridMs = Math.floorDiv(nowMs, CENTER_FRAME_MS) * CENTER_FRAME_MS;
        List<CenterJob> jobs = new ArrayList<>();
        for (Chain chain : chains.values()) {
            if (chain.center == null || gridMs <= chain.centerFrameAt) continue;
            long from = chain.centerFrameAt == Long.MIN_VALUE ? gridMs
                : Math.max(chain.centerFrameAt + CENTER_FRAME_MS, gridMs - (CENTER_CATCH_UP_MAX - 1) * CENTER_FRAME_MS);
            chain.centerFrameAt = gridMs;
            List<CenterMinute> minutes = new ArrayList<>();
            for (long minute = from; minute <= gridMs; minute += CENTER_FRAME_MS) {
                ZonedDateTime at = at(minute);
                LocalDateTime local = at.toLocalDateTime();
                if (!chain.center.inSession(local)) continue;
                LocalDate day = chain.sessions.tradingDayOf(at);
                int ordinal = ordinal(day);
                if (ordinal < 0) continue;
                double tau = productionTau(chain.spec.expiryDate(), day);
                if (!(tau > 0)) continue;
                minutes.add(new CenterMinute(local, minute, day, ordinal, tau));
            }
            if (minutes.isEmpty()) continue;
            // the book holds today's quotes only: a made-up minute of another trading day has no data
            CenterMinute latest = minutes.get(minutes.size() - 1);
            List<SmilePoint> points = framePoints(chain, latest.day(), gridMs);
            minutes.removeIf(minute -> points != null && !minute.day().equals(latest.day()));
            jobs.add(new CenterJob(chain, minutes, points == null ? Double.NaN : forward(chain),
                points == null ? null : List.copyOf(points)));
        }
        return jobs;
    }

    /**
     * The grid frame's points, or null when the frame has no data: no book of
     * that trading day, no futures mid at most {@link #CENTER_MAX_FORWARD_AGE_MS}
     * old, or no option quoted yet.
     *
     * <p>Unlike the table and the display curve, which show every vol against
     * the current forward and the configured rate, the centre solves each
     * premium itself, at a zero rate and against {@link Chain#quoteForwards}:
     * that is how the research's B1/B2 frames are built, and the centre's band
     * is calibrated on those.</p>
     */
    private List<SmilePoint> framePoints(Chain chain, LocalDate day, long gridMs) {
        if (chain.book == null || !day.equals(chain.book.tradingDay())) return null;
        OptionQuote futures = chain.book.underlying();
        double forward = forward(chain);
        if (futures == null || !(forward > 0)) return null;
        if (futures.eventTimeMs() > 0 && gridMs - futures.eventTimeMs() > CENTER_MAX_FORWARD_AGE_MS) {
            return null;
        }
        if (chain.rows.isEmpty()) return null;
        List<SmilePoints.RawQuote> quotes = new ArrayList<>(chain.quoteForwards.size());
        for (Map.Entry<String, Double> entry : chain.quoteForwards.entrySet()) {
            OptionPanelModel.Terms term = chain.spec.terms().get(entry.getKey());
            OptionQuote quote = chain.book.quote(entry.getKey());
            if (term == null || quote == null) continue;
            quotes.add(new SmilePoints.RawQuote(term.call(), term.strike(),
                quote.hasBid() ? quote.bid() : Double.NaN, quote.hasAsk() ? quote.ask() : Double.NaN,
                entry.getValue()));
        }
        // zero rate and each quote's own forward, exactly as the research builds its frames
        return SmilePoints.build(quotes, chain.years, forward, FitConfig.DEFAULT);
    }

    /** Refits the chains whose quotes moved and whose turn has come, within this cycle's budget. */
    private void refitDue(long nowMs) {
        int budget = MAX_FITS_PER_SNAPSHOT;
        for (Chain chain : chains.values()) {
            if (budget == 0) return;
            if (chain.book == null || chain.years <= 0) continue;
            if (chain.quotesChangedAt <= chain.lastFitAt) continue;
            if (chain.lastFitAt != 0 && nowMs - chain.lastFitAt < fitIntervalMs) continue;
            budget--;
            fit(chain, nowMs);
        }
    }

    /**
     * Fits one chain from the rows already valued, so the curve passes through
     * the same vols the table and the scatter show.
     */
    private void fit(Chain chain, long nowMs) {
        double forward = forward(chain);
        double tau = chain.years;
        if (!(forward > 0) || !(tau > 0)) return;
        List<SmilePoint> points = points(chain, forward, tau);
        // the display fit gates with the centre's spread reference but never
        // feeds it: the centre's history is one frame per grid minute
        double spreadRef = chain.centerSpreadRef;
        InstantCurve.Result result = InstantCurve.of(points, tau, chain.fitPrevious, spreadRef);
        chain.fit = result;
        chain.lastFitAt = nowMs;
        // the warm start follows every fitted frame, normal or not, exactly as the reference does
        if (result.fitted() && result.skeleton() != null) chain.fitPrevious = result.skeleton();
    }

    /** The chain's rows as smile points, from the vols already shown in the table. */
    private static List<SmilePoint> points(Chain chain, double forward, double tau) {
        List<SmilePoints.VolQuote> quotes = new ArrayList<>(chain.rows.size());
        for (OptionPanelModel.Row row : chain.rows.values()) {
            quotes.add(new SmilePoints.VolQuote(row.call(), row.strike(),
                row.bidVol() == null ? Double.NaN : row.bidVol(),
                row.askVol() == null ? Double.NaN : row.askVol(),
                forward));
        }
        return SmilePoints.fromVols(quotes, tau, forward, FitConfig.DEFAULT);
    }

    /**
     * The curve block of one chain. {@code raw} is the SVI skeleton, {@code
     * instant} the single-frame curve; the two are equal when {@code
     * residualOff} is true. {@code strikes} is published alongside so the page
     * does not have to redo {@code forward * exp(k)}.
     */
    private static Map<String, Object> fitMap(Chain chain) {
        InstantCurve.Result fit = chain.fit;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("atMs", chain.lastFitAt == 0 ? null : chain.lastFitAt);
        if (fit == null) {
            out.put("fitted", false);
            return out;
        }
        out.put("fitted", fit.fitted());
        out.put("normal", fit.normal());
        out.put("residualOff", fit.gatedOut());
        out.put("alpha", round6(fit.alpha()));
        out.put("pointsInDomain", fit.pointsInDomain());
        out.put("pointsAtm", fit.pointsAtm());
        out.put("liquidPoints", fit.liquidPoints());
        out.put("liquidLeft", fit.liquidLeft());
        out.put("liquidRight", fit.liquidRight());
        out.put("medianSpread", round6(fit.medianSpread()));
        out.put("spreadCap", round6(fit.medianSpreadCap()));
        if (fit.ks() == null) return out;
        double forward = chain.book == null || chain.book.underlying() == null
            ? Double.NaN : chain.book.underlying().mid();
        out.put("forward", forward > 0 ? round6(forward) : null);
        out.put("tau", round6(chain.years));
        double[] strikes = new double[fit.ks().length];
        for (int i = 0; i < strikes.length; i++) {
            strikes[i] = forward > 0 ? round6(forward * Math.exp(fit.ks()[i])) : Double.NaN;
        }
        out.put("k", fit.ks());
        out.put("strikes", strikes);
        out.put("raw", fit.raw());
        out.put("instant", fit.instant());
        return out;
    }

    private List<Alarm> alarms(long nowMs) {
        List<Alarm> out = new ArrayList<>();
        if (feedState != QuoteCenterFeed.State.UP) {
            out.add(new Alarm(FEED_DISCONNECTED, null, feedDownSince == 0 ? null : feedDownSince, null,
                feedError.isEmpty() ? feedState.name() : feedError));
        }
        if (!bootstrapError.isEmpty()) {
            out.add(new Alarm(REDIS_BOOTSTRAP_FAILED, null, null, null, bootstrapError));
        }
        // while the feed is down its silence is already reported above
        if (feedState != QuoteCenterFeed.State.UP) return out;
        ZonedDateTime now = at(nowMs);
        for (Chain chain : chains.values()) {
            long lastSeen = Math.max(chain.lastReceiveAt, startedAt);
            boolean lost = chain.sessions.expectTicks(now, chain.spec.feedLossMs())
                && nowMs - lastSeen >= chain.spec.feedLossMs();
            if (lost && chain.lostSince == 0) chain.lostSince = nowMs;
            if (!lost) chain.lostSince = 0;
            if (lost) {
                out.add(new Alarm(FUTURES_FEED_LOST, chain.spec.underlyingId(), chain.lostSince,
                    nowMs - lastSeen, null));
            }
        }
        return out;
    }

    private Map<String, Object> chainMap(Chain chain, long nowMs, ZonedDateTime now, List<Alarm> alarms) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chainId", chain.spec.underlyingId());
        out.put("version", version);
        out.put("publishedAt", nowMs);
        out.put("tradingDay", chain.book == null ? null : OptionQuote.toDay(chain.book.tradingDay()));
        out.put("expiryDate", chain.spec.expiryDate().toString());
        out.put("years", round6(chain.years));
        out.put("rate", rate);
        out.put("expectedTicks", chain.sessions.expectTicks(now, chain.spec.feedLossMs()));
        out.put("futures", chain.book == null || chain.book.underlying() == null ? null
            : futuresMap(chain.spec.underlyingId(), chain.book.underlying(), nowMs));

        Map<String, Object> feed = new LinkedHashMap<>();
        feed.put("state", feedState.name());
        feed.put("lastError", feedError);
        feed.put("sessions", feedSessions);
        feed.put("downSinceMs", feedDownSince == 0 ? null : feedDownSince);
        out.put("feed", feed);

        Map<String, Object> bootstrap = new LinkedHashMap<>();
        bootstrap.put("atMs", bootstrapAt == 0 ? null : bootstrapAt);
        bootstrap.put("millis", bootstrapMillis);
        bootstrap.put("error", bootstrapError);
        bootstrap.put("redisContracts", chain.fromRedis.size());
        bootstrap.put("redisKept", chain.kept);
        bootstrap.put("feedNewer", chain.newer);
        bootstrap.put("sameBook", chain.same);
        bootstrap.put("onlyFeed", chain.onlyFeed);
        out.put("bootstrap", bootstrap);

        List<Map<String, Object>> chainAlarms = new ArrayList<>();
        for (Alarm alarm : alarms) {
            if (alarm.chainId() == null || alarm.chainId().equals(chain.spec.underlyingId())) {
                chainAlarms.add(alarmMap(alarm));
            }
        }
        out.put("alarms", chainAlarms);
        out.put("fit", fitMap(chain));
        out.put("center", centerMap(chain, nowMs));

        SurfaceCenter.View view = publishedView(chain);
        double forward = chain.book == null ? Double.NaN : forward(chain);
        List<Map<String, Object>> options = new ArrayList<>(chain.rows.size());
        for (OptionPanelModel.Terms term : chain.spec.terms().values()) {
            OptionPanelModel.Row row = chain.rows.get(term.instrumentId());
            if (row != null) options.add(optionMap(row, nowMs, view, forward, chain.spec.optionTick()));
        }
        out.put("options", options);
        return out;
    }

    /**
     * The centre block of one chain: the centre on the 161-point grid, its
     * band half-width {@code thetaC} there, and the calibration behind it.
     * {@code status} says why there is no centre: {@code UNSUPPORTED} (the
     * research has no sessions or IV prior for the product, see {@code
     * error}), {@code SEEDING} (no frame has converged yet), {@code WARMING}
     * (seeded less than four trading days ago — the research does not trade
     * on such a centre) or {@code READY}.
     *
     * <p>The grid and band are evaluated with the forward and horizon of the
     * centre's own last frame, so they stay one consistent minute-old picture
     * even while the display fit moves every few seconds.</p>
     */
    private Map<String, Object> centerMap(Chain chain, long nowMs) {
        Map<String, Object> out = new LinkedHashMap<>();
        CentreFrame frame = centreMode == CentreMode.COMPUTE ? frameOf(chain, nowMs, 0) : chain.received;
        if (frame == null) {
            // a display panel that has not heard from the centre service yet
            out.put("status", "OFFLINE");
            out.put("error", "no frame from the centre service");
            return out;
        }
        if (centreMode == CentreMode.RECEIVE) {
            long age = Math.max(0, nowMs - chain.receivedAt);
            out.put("frameAgeMs", age);
            out.put("stale", age > CENTRE_STALE_MS);
            out.put("adjustRevision", frame.adjustRevision());
        }
        if (frame.status() == CentreFrame.Status.UNSUPPORTED) {
            out.put("status", "UNSUPPORTED");
            out.put("error", frame.error());
            return out;
        }
        out.put("product", frame.product());
        out.put("halfLifeS", frame.halfLifeS());
        out.put("floorLag", round6(frame.floorLag()));
        out.put("floorLoo", round6(frame.floorLoo()));
        double spreadRef = frame.spreadRef();
        out.put("spreadRef", Double.isFinite(spreadRef) ? round6(spreadRef) : null);
        out.put("thin", FitConfig.DEFAULT.thin(spreadRef));
        out.put("spreadMult", CenterBand.SPREAD_MULT);
        out.put("optionTick", chain.spec.optionTick());
        SurfaceCenter.View view = frame.view();
        if (view == null) {
            out.put("status", "SEEDING");
            return out;
        }
        out.put("status", frame.status().name());
        out.put("atMs", view.atMs());
        out.put("tradingDay", view.tradingDay().toString());
        out.put("seedDay", view.seedDay().toString());
        out.put("records", view.records());
        out.put("forward", round6(view.forward()));
        out.put("tau", round6(view.tau()));
        BandProfile profile = view.profile();
        out.put("z", round6(profile.z()));
        out.put("sLag", rounded(profile.sLag()));
        out.put("sLoo", rounded(profile.sLoo()));
        StrikeOffsets adjust = view.adjust();
        boolean adjusted = !adjust.isEmpty();
        // with an adjustment the curve is drawn through its strikes too, so a one-strike offset
        // shows at full height instead of being cut by the 0.25% grid
        double[] grid = adjusted ? withKnots(SurfaceCenter.KGRID, adjust, view.forward()) : SurfaceCenter.KGRID;
        double[] theta = new double[grid.length];
        double[] strikes = new double[grid.length];
        double[] center = new double[grid.length];
        double[] raw = new double[grid.length];
        for (int i = 0; i < grid.length; i++) {
            double strike = view.forward() * Math.exp(grid[i]);
            center[i] = round6(view.centerAt(grid[i], strike));
            raw[i] = round6(CenterBand.centerAt(view.center(), grid[i]));
            theta[i] = round6(CenterBand.thetaC(view.centerAt(grid[i], strike), profile, view.forward(), view.tau(),
                chain.spec.optionTick(), grid[i]));
            strikes[i] = round6(strike);
        }
        out.put("k", grid);
        out.put("strikes", strikes);
        out.put("center", center);
        out.put("thetaC", theta);
        if (adjusted) {
            // the fitted centre on the same points, drawn beside the adjusted one
            out.put("centerRaw", raw);
            out.put("adjustStrikes", adjust.strikes());
            out.put("adjustOffsets", rounded(adjust.offsets()));
        }
        out.put("adjustRevision", frame.adjustRevision());
        return out;
    }

    /** {@code grid} with the knots' ln(K/F) inside its range added, ascending, without duplicates. */
    private static double[] withKnots(double[] grid, StrikeOffsets adjust, double forward) {
        TreeSet<Double> points = new TreeSet<>();
        for (double k : grid) points.add(k);
        for (double strike : adjust.strikes()) {
            double k = Math.log(strike / forward);
            if (CenterBand.inRange(k)) points.add(k);
        }
        double[] out = new double[points.size()];
        int i = 0;
        for (double k : points) out[i++] = k;
        return out;
    }

    private static double[] rounded(double[] values) {
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) out[i] = round6(values[i]);
        return out;
    }

    private static Map<String, Object> futuresMap(String instrumentId, OptionQuote quote, long nowMs) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("instrumentId", instrumentId);
        out.put("bid", quote.hasBid() ? quote.bid() : null);
        out.put("bidQty", quote.bidQty());
        out.put("ask", quote.hasAsk() ? quote.ask() : null);
        out.put("askQty", quote.askQty());
        out.put("mid", quote.hasBid() && quote.hasAsk() ? quote.mid() : null);
        out.put("last", positive(quote.lastPrice()));
        out.put("volume", quote.volume());
        out.put("openInterest", quote.openInterest());
        out.put("eventTimeMs", quote.eventTimeMs());
        out.put("ageMs", Math.max(0, nowMs - quote.eventTimeMs()));
        out.put("ticks", quote.sequence());
        return out;
    }

    /**
     * One option row. With a centre, {@code centerVol} is the centre at the
     * strike against the current forward, {@code thetaC} its band half-width,
     * and {@code bandVol} the tradable half-width {@code thetaC + 1.5 * half
     * spread} of this row's own quote (null without a two-sided quote). All
     * three are null outside the centre's grid.
     */
    private static Map<String, Object> optionMap(OptionPanelModel.Row row, long nowMs,
                                                 SurfaceCenter.View view, double forward,
                                                 double optionTick) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("instrumentId", row.instrumentId());
        out.put("call", row.call());
        out.put("strike", row.strike());
        out.put("bid", row.bidQty() > 0 ? row.bid() : null);
        out.put("bidQty", row.bidQty());
        out.put("ask", row.askQty() > 0 ? row.ask() : null);
        out.put("askQty", row.askQty());
        out.put("bidVol", round(row.bidVol()));
        out.put("askVol", round(row.askVol()));
        out.put("midVol", round(row.midVol()));
        out.put("crossed", row.crossed());
        out.put("last", positive(row.lastPrice()));
        out.put("volume", row.volume());
        out.put("openInterest", row.openInterest());
        out.put("upperLimit", positive(row.upperLimit()));
        out.put("lowerLimit", positive(row.lowerLimit()));
        out.put("eventTimeMs", row.eventTimeMs());
        out.put("ageMs", Math.max(0, nowMs - row.eventTimeMs()));
        Double centerVol = null;
        Double thetaC = null;
        Double bandVol = null;
        if (view != null && forward > 0) {
            double logMoneyness = Math.log(row.strike() / forward);
            if (CenterBand.inRange(logMoneyness)) {
                double centre = view.centerAt(logMoneyness, row.strike());
                double theta = CenterBand.thetaC(centre, view.profile(), forward, view.tau(),
                    optionTick, logMoneyness);
                centerVol = round6(centre);
                thetaC = round6(theta);
                if (row.bidVol() != null && row.askVol() != null) {
                    double halfSpread = 0.5 * (row.askVol() - row.bidVol());
                    bandVol = round6(theta + CenterBand.SPREAD_MULT * halfSpread);
                }
            }
        }
        out.put("centerVol", centerVol);
        out.put("thetaC", thetaC);
        out.put("bandVol", bandVol);
        return out;
    }

    private static Map<String, Object> alarmMap(Alarm alarm) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", alarm.code());
        out.put("chainId", alarm.chainId());
        out.put("sinceMs", alarm.sinceMs());
        out.put("silentMs", alarm.silentMs());
        out.put("detail", alarm.detail());
        return out;
    }

    /**
     * How old a record may be and still be shown. A contract whose book last
     * moved a day or two ago is not a leftover — some months barely trade, and
     * GFEX's options in particular sat two days behind their futures. Each row
     * carries its own age, so the page says how stale it is; dropping it would
     * hide a real quote behind a blank cell.
     *
     * <p>Older than this is a leftover of an expired month, not the market.</p>
     */
    private static final long SHOW_MAX_AGE_MS = 3L * 86_400_000L;

    private void apply(Chain chain, String instrumentId, OptionQuote quote, Source source, long nowMs) {
        // The quote cache and the quote center stamp every record with the
        // exchange's trading day. The CTP adapter has no such field, so its
        // frames carry day 0 and the session clock has to supply the day.
        boolean feedCarriesDay = quote.tradingDay() > 0;
        LocalDate sessionDay = chain.sessions.tradingDayOf(at(nowMs));
        if (chain.book == null) {
            // Nothing older than the window above is the market now.
            if (quote.eventTimeMs() > 0 && nowMs - quote.eventTimeMs() >= SHOW_MAX_AGE_MS) {
                if (source == Source.SNAPSHOT) account(chain, instrumentId, false, false);
                return;
            }
            openBook(chain, bookDay(quote, sessionDay, nowMs), nowMs);
        } else if (feedCarriesDay && quote.tradingDay() > OptionQuote.toDay(chain.book.tradingDay())) {
            // the contracts rolled to a new trading day: a new session starts empty
            if (source != Source.REDIS) rebootstrapRequested = true;
            openBook(chain, bookDay(quote, sessionDay, nowMs), nowMs);
        } else if (!feedCarriesDay
            && sessionDay != null && !sessionDay.equals(chain.book.tradingDay())) {
            // A feed without a trading day can only roll on the clock. Without
            // this a panel that runs through the night keeps yesterday's book,
            // tau and trading day until it is restarted.
            openBook(chain, sessionDay, nowMs);
        }
        OptionQuoteBook.Result result = chain.book.apply(instrumentId, quote);
        if (source == Source.REDIS) chain.fromRedis.add(instrumentId);
        if (result.change() == OptionQuoteBook.Change.OTHER_DAY
            || result.change() == OptionQuoteBook.Change.STALE) {
            if (source == Source.SNAPSHOT) account(chain, instrumentId, false, false);
            return;
        }
        OptionQuote stored = result.after();
        if (instrumentId.equals(chain.spec.underlyingId())) {
            if (source != Source.REDIS) chain.lastReceiveAt = nowMs;
            boolean forwardMoved = result.change() == OptionQuoteBook.Change.NEW
                || Double.compare(result.before().mid(), stored.mid()) != 0;
            if (forwardMoved) {
                revalueChain(chain, nowMs);
                chain.quotesChangedAt = nowMs;
            }
            // quotes that arrived before any futures quote take the first forward seen
            double mid = stored.mid();
            if (mid > 0) chain.quoteForwards.replaceAll((id, f) -> f > 0 ? f : mid);
        } else {
            chain.quoteForwards.put(instrumentId, forward(chain));
            OptionPanelModel.Terms term = chain.spec.terms().get(instrumentId);
            OptionPanelModel.Row row = chain.rows.get(instrumentId);
            if (result.pricesMoved() || row == null) {
                revalueOption(chain, term, stored);
                chain.quotesChangedAt = nowMs;
            } else {
                chain.rows.put(instrumentId, OptionPanelModel.withState(row, stored));
            }
        }
        if (source == Source.SNAPSHOT) {
            account(chain, instrumentId, true,
                result.before() != null && result.before().sameBook(stored));
        }
        dirty = true;
    }

    /**
     * The trading day a book opened now belongs to. A stamped quote says so
     * itself; an unstamped one (the CTP adapter) is dated by the session clock,
     * and outside any session by the wall clock, so the panel still shows a day
     * instead of refusing the quote.
     */
    private static LocalDate bookDay(OptionQuote first, LocalDate sessionDay, long nowMs) {
        if (first.tradingDay() > 0) return dateOf(first.tradingDay());
        return sessionDay != null ? sessionDay : at(nowMs).toLocalDate();
    }

    private void openBook(Chain chain, LocalDate tradingDay, long nowMs) {
        chain.book = OptionQuoteBook.empty(chain.spec.underlyingId(), tradingDay);
        chain.rows.clear();
        chain.quoteForwards.clear();
        chain.years = productionTau(chain.spec.expiryDate(), tradingDay);
        chain.fit = null;
        chain.fitPrevious = null;
        chain.lastFitAt = 0;
    }

    /** Every option against the new forward: the futures mid moved. */
    private void revalueChain(Chain chain, long nowMs) {
        if (chain.book != null) {
            chain.years = productionTau(chain.spec.expiryDate(), chain.book.tradingDay());
        }
        double forward = forward(chain);
        for (OptionPanelModel.Terms term : chain.spec.terms().values()) {
            OptionQuote quote = chain.book.quote(term.instrumentId());
            if (quote == null) {
                chain.rows.remove(term.instrumentId());
            } else {
                chain.rows.put(term.instrumentId(), model.value(term, quote, forward, chain.years));
                solvedRows++;
            }
        }
        chainValuations++;
    }

    /** One option against the current forward: its bid or ask moved. */
    private void revalueOption(Chain chain, OptionPanelModel.Terms term, OptionQuote quote) {
        chain.rows.put(term.instrumentId(), model.value(term, quote, forward(chain), chain.years));
        solvedRows++;
    }

    private static double forward(Chain chain) {
        OptionQuote futures = chain.book.underlying();
        return futures == null ? Double.NaN : futures.mid();
    }

    private void account(Chain chain, String instrumentId, boolean applied, boolean sameBook) {
        if (!chain.fromRedis.contains(instrumentId)) {
            chain.onlyFeed++;
        } else if (!applied) {
            chain.kept++;
        } else if (sameBook) {
            chain.same++;
        } else {
            chain.newer++;
        }
    }

    /**
     * Years to expiry in the trading system's convention:
     * {@code (expiry - tradingDay + 1) / 365}, whole calendar days.
     *
     * <p>Not the wall clock. The quoting engine counts days, so a panel that
     * shrank tau minute by minute through the session would show implied vols
     * drifting against the ones the strategy sees. On the expiry date itself
     * this is one day, and a date already past is zero.</p>
     */
    /** A trading day as the venue spells it, {@code 20261211}, as a date. */
    static LocalDate dateOf(int tradingDay) {
        return LocalDate.of(tradingDay / 10_000, tradingDay / 100 % 100, tradingDay % 100);
    }

    static double productionTau(LocalDate expiryDate, LocalDate tradingDay) {
        if (tradingDay == null) return 0;
        long days = ChronoUnit.DAYS.between(tradingDay, expiryDate) + 1;
        return days <= 0 ? 0 : days / 365.0;
    }

    private static ZonedDateTime at(long nowMs) {
        return Instant.ofEpochMilli(nowMs).atZone(ZONE);
    }

    private static Double positive(double value) {
        return value > 0 ? value : null;
    }

    private static Double round(Double value) {
        return value == null ? null : round6(value);
    }

    private static double round6(double value) {
        return Math.round(value * 1_000_000d) / 1_000_000d;
    }
}
