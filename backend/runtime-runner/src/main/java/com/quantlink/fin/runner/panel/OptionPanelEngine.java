package com.quantlink.fin.runner.panel;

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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * publishing thread takes snapshots.</p>
 */
public final class OptionPanelEngine {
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
    public record ChainSpec(String underlyingId, Map<String, OptionPanelModel.Terms> terms,
                            LocalDate expiryDate, List<TradingSessions.Phase> phases,
                            long feedLossMs) {
    }

    /** Something wrong with the data the panel shows. */
    public record Alarm(String code, String chainId, Long sinceMs, Long silentMs, String detail) {
    }

    private final OptionPanelModel model;
    private final double rate;
    private final Map<String, Chain> chains = new LinkedHashMap<>();
    private final Map<String, Chain> byInstrument = new HashMap<>();
    private final Set<LocalDate> tradingDays;
    private final long startedAt;
    private final long fitIntervalMs;
    /**
     * Fitting is CPU work under the ingest lock, so a publish cycle only spends
     * a bounded slice on it: the rest of the chains are picked up next cycle,
     * which costs at most a couple of seconds on a twenty product screen.
     */
    private static final int MAX_FITS_PER_SNAPSHOT = 4;
    /** A curve every three seconds is faster than a market maker changes shape. */
    static final long DEFAULT_FIT_INTERVAL_MS = 3_000;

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

    public OptionPanelEngine(List<ChainSpec> specs, double rate, Set<LocalDate> tradingDays,
                             long startedAt) {
        this(specs, rate, tradingDays, startedAt, DEFAULT_FIT_INTERVAL_MS);
    }

    /**
     * @param fitIntervalMs how often one chain's curve may be refitted; the fit
     *                      is deliberately slower than the quote stream, because
     *                      twenty chains refitted on every tick would trade CPU
     *                      for a curve nobody can read
     */
    public OptionPanelEngine(List<ChainSpec> specs, double rate, Set<LocalDate> tradingDays,
                             long startedAt, long fitIntervalMs) {
        this.model = new OptionPanelModel(rate);
        this.rate = rate;
        this.fitIntervalMs = Math.max(0, fitIntervalMs);
        this.tradingDays = Set.copyOf(tradingDays);
        this.startedAt = startedAt;
        for (ChainSpec spec : specs) {
            Chain chain = new Chain(spec);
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
        List<SmilePoints.VolQuote> quotes = new ArrayList<>(chain.rows.size());
        for (OptionPanelModel.Row row : chain.rows.values()) {
            quotes.add(new SmilePoints.VolQuote(row.call(), row.strike(),
                row.bidVol() == null ? Double.NaN : row.bidVol(),
                row.askVol() == null ? Double.NaN : row.askVol(),
                forward));
        }
        List<SmilePoint> points = SmilePoints.fromVols(quotes, tau, forward, FitConfig.DEFAULT);
        InstantCurve.Result result = InstantCurve.of(points, tau, chain.fitPrevious);
        chain.fit = result;
        chain.lastFitAt = nowMs;
        // the warm start follows every fitted frame, normal or not, exactly as
        // the reference does: only the centre (not implemented yet) is gated
        if (result.fitted() && result.skeleton() != null) chain.fitPrevious = result.skeleton();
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

        List<Map<String, Object>> options = new ArrayList<>(chain.rows.size());
        for (OptionPanelModel.Terms term : chain.spec.terms().values()) {
            OptionPanelModel.Row row = chain.rows.get(term.instrumentId());
            if (row != null) options.add(optionMap(row, nowMs));
        }
        out.put("options", options);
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

    private static Map<String, Object> optionMap(OptionPanelModel.Row row, long nowMs) {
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
        } else {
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
