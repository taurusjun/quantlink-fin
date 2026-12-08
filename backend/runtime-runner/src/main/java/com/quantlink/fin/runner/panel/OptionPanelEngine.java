package com.quantlink.fin.runner.panel;

import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.OptionQuoteBook;
import com.quantlink.fin.runtime.panel.TradingSessions;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
    private static final long YEAR_MS = 365L * 86_400_000L;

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
        this.model = new OptionPanelModel(rate);
        this.rate = rate;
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
        ZonedDateTime now = at(nowMs);
        List<Map<String, Object>> out = new ArrayList<>(chains.size());
        for (Chain chain : chains.values()) {
            out.add(chainMap(chain, nowMs, now, alarms));
        }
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

    private void apply(Chain chain, String instrumentId, OptionQuote quote, Source source, long nowMs) {
        if (chain.book == null) {
            // The chain opens on the state of the trading day it is now, and on
            // the previous day's closing state while the night session has not
            // started yet: at 20:15 the quote cache still holds today's close,
            // which is the last known book, not a leftover to throw away. An
            // older day is a leftover.
            LocalDate today = chain.sessions.tradingDayOf(at(nowMs));
            if (today != null) {
                int current = OptionQuote.toDay(today);
                int previous = OptionQuote.toDay(chain.sessions.previousTradingDay(today));
                if (quote.tradingDay() != current && quote.tradingDay() != previous) {
                    if (source == Source.SNAPSHOT) account(chain, instrumentId, false, false);
                    return;
                }
            }
            openBook(chain, quote, nowMs);
        } else if (quote.tradingDay() > OptionQuote.toDay(chain.book.tradingDay())) {
            // the contracts rolled to a new trading day: a new session starts empty
            if (source != Source.REDIS) rebootstrapRequested = true;
            openBook(chain, quote, nowMs);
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
            if (forwardMoved) revalueChain(chain, nowMs);
        } else {
            OptionPanelModel.Terms term = chain.spec.terms().get(instrumentId);
            OptionPanelModel.Row row = chain.rows.get(instrumentId);
            if (result.pricesMoved() || row == null) {
                revalueOption(chain, term, stored);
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

    private void openBook(Chain chain, OptionQuote first, long nowMs) {
        chain.book = OptionQuoteBook.empty(chain.spec.underlyingId(),
            LocalDate.of(first.tradingDay() / 10_000, first.tradingDay() / 100 % 100,
                first.tradingDay() % 100));
        chain.rows.clear();
        chain.years = yearsUntil(chain.spec.expiryDate(), nowMs);
    }

    /** Every option against the new forward: the futures mid moved. */
    private void revalueChain(Chain chain, long nowMs) {
        chain.years = yearsUntil(chain.spec.expiryDate(), nowMs);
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

    /** Years from now to 15:00 of the expiry date; 0 once the options have expired. */
    static double yearsUntil(LocalDate expiryDate, long nowMs) {
        long expiryMs = expiryDate.atTime(15, 0).atZone(ZONE).toInstant().toEpochMilli();
        return expiryMs <= nowMs ? 0 : Math.max((expiryMs - nowMs) / (double) YEAR_MS, 60_000.0 / YEAR_MS);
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
