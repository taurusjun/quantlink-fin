package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.runtime.panel.center.CenterBand;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Research m17's taker surface mean reversion, as one single-threaded state
 * machine: quotes, timer, fills and centre views go in; order intents and alerts
 * come out. It does no IO of its own, so the runner can drive it from the
 * strategy thread and the tests can drive it from a script.
 *
 * <p>docs/architecture/32-波动率曲面回归策略.md maps every rule to the research.</p>
 */
final class VolRevEngine {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** A futures mid older than this is no forward: no frame, exit check or hedge on it. */
    static final long FORWARD_MAX_AGE_MS = 60_000;
    /** The loss alert re-arms only once the group PnL is back above this share of {@code -maxLoss}. */
    static final double LOSS_REARM_SHARE = 0.9;

    /** Where orders go; the runner wires it to the Aeron gateway. */
    interface Orders {
        /** @return the client order id; throws when the gateway rejects the order */
        long submit(OrderIntent intent) throws Exception;

        double alignPrice(String instrumentId, Side side, double price);
    }

    /** Alerts leave the strategy thread through here; the runner sends them from its state thread. */
    interface Alerts {
        void alert(String code, String instrumentId, String message);
    }

    record OptionTerm(String id, boolean call, double strike) {
    }

    /**
     * Terms of an option of {@code underlying} read from its code, or null:
     * the futures code, an optional dash, C or P, an optional dash, the strike.
     * Covers SHFE {@code ag2702C8000}, DCE {@code m2701-C-3000} and CZCE {@code SR701C5000}.
     */
    static OptionTerm optionTerm(String id, String underlying) {
        if (id == null || id.length() <= underlying.length() || !id.startsWith(underlying)) return null;
        int at = underlying.length();
        if (id.charAt(at) == '-') at++;
        if (at >= id.length()) return null;
        char side = id.charAt(at);
        if (side != 'C' && side != 'P') return null;
        at++;
        if (at < id.length() && id.charAt(at) == '-') at++;
        String strike = id.substring(at);
        if (strike.isEmpty() || !strike.matches("\\d+(\\.\\d+)?")) return null;
        return new OptionTerm(id, side == 'C', Double.parseDouble(strike));
    }

    /**
     * Static description of one chain, from the instrument master.
     *
     * @param phases the product's intraday phases: the strategy trades only inside continuous
     *               phases, from {@code phaseStartDelaySec} after each one begins
     */
    record ChainSpec(String underlying, String product, LocalDate optionExpiry,
                     double optionTick, double optionMultiplier, double futuresMultiplier,
                     List<TradingSessions.Phase> phases) {
        ChainSpec {
            phases = List.copyOf(phases);
            if (phases.stream().noneMatch(TradingSessions.Phase::continuous)) {
                throw new IllegalArgumentException("no continuous trading phase for " + underlying);
            }
        }
    }

    record Quote(double bid, double ask, long atMs) {
        boolean twoSided() {
            return bid > 0 && ask > 0 && ask >= bid;
        }

        double mid() {
            return 0.5 * (bid + ask);
        }
    }

    /** One period's PnL, or the group's. */
    record Totals(double realized, double unrealized, double fees, boolean marked) {
        double pnl() {
            return realized - fees + unrealized;
        }

        Totals plus(Totals other) {
            return new Totals(realized + other.realized, unrealized + other.unrealized,
                fees + other.fees, marked && other.marked);
        }
    }

    enum Kind { ENTRY, EXIT, HEDGE }

    static final class Lot {
        final long id;
        final String code;
        final boolean call;
        final double strike;
        /** +1 long, -1 short. */
        final int side;
        int qty;
        double entryPx;
        final LocalDate entryDay;
        final double entryIv;
        long nextCheckMs;
        /** The last check found the book too wide: check again on the contract's next acceptable quote. */
        boolean awaitQuote;
        boolean retryExit;
        long pendingOrder;

        Lot(long id, String code, boolean call, double strike, int side, int qty, double entryPx,
            LocalDate entryDay, double entryIv, long nextCheckMs) {
            this.id = id;
            this.code = code;
            this.call = call;
            this.strike = strike;
            this.side = side;
            this.qty = qty;
            this.entryPx = entryPx;
            this.entryDay = entryDay;
            this.entryIv = entryIv;
            this.nextCheckMs = nextCheckMs;
        }
    }

    static final class Pending {
        final long id;
        final Kind kind;
        final Chain chain;
        final String code;
        final int side;
        final int qty;
        final String offset;
        final Lot lot;
        final double entryIv;
        int filled;
        int terminalFilled = -1;

        Pending(long id, Kind kind, Chain chain, String code, int side, int qty, String offset,
                Lot lot, double entryIv) {
            this.id = id;
            this.kind = kind;
            this.chain = chain;
            this.code = code;
            this.side = side;
            this.qty = qty;
            this.offset = offset;
            this.lot = lot;
            this.entryIv = entryIv;
        }
    }

    static final class Chain {
        final ChainSpec spec;
        VolRevConfig.Mode mode;
        /** The chain's options, discovered from the feed: the instrument master need not list them all. */
        final Map<String, OptionTerm> options = new HashMap<>();
        final Map<String, Quote> quotes = new HashMap<>();
        Quote futures;
        SurfaceCenter.View view;
        LocalDate tradingDay;
        final Map<LocalDate, Double> anchors = new HashMap<>();
        int ticksToday;
        long lastFrameMs = Long.MIN_VALUE;
        /** The day's first futures quote has arrived: carried lots are checked from it on. */
        boolean dayOpened;
        final Set<String> disarmedBuy = new HashSet<>();
        final Set<String> disarmedSell = new HashSet<>();
        final Map<String, Double> robustHs = new HashMap<>();
        /** Code -> +1 buy / -1 sell: an entry whose FAK came back short, retried on the next tick. */
        final Map<String, Integer> retryEntry = new HashMap<>();
        final List<Lot> lots = new ArrayList<>();
        final Map<String, Double> markIv = new HashMap<>();
        int futNet;
        double futAvg;
        long pendingHedge;
        // period ledger
        LocalDate periodStart;
        double realized;
        double fees;
        boolean expired;
        boolean s0Warned;

        Chain(ChainSpec spec, VolRevConfig.Mode mode) {
            this.spec = spec;
            this.mode = mode;
        }

        double s0() {
            Double value = tradingDay == null ? null : anchors.get(tradingDay);
            return value == null ? Double.NaN : value;
        }

        double forward(long nowMs) {
            if (futures == null || !futures.twoSided() || nowMs - futures.atMs() > FORWARD_MAX_AGE_MS) {
                return Double.NaN;
            }
            return futures.mid();
        }

        double tau() {
            if (tradingDay == null) return 0;
            long days = ChronoUnit.DAYS.between(tradingDay, spec.optionExpiry()) + 1;
            return days <= 0 ? 0 : days / 365.0;
        }

        /** The strategy's own net position in an option, signed. */
        int lotsNet(String code) {
            int qty = 0;
            for (Lot lot : lots) if (lot.code.equals(code)) qty += lot.side * lot.qty;
            return qty;
        }

        int lotsIn(String code) {
            int qty = 0;
            for (Lot lot : lots) if (lot.code.equals(code)) qty += lot.qty;
            return qty;
        }

        boolean hasPositions() {
            return !lots.isEmpty() || futNet != 0;
        }
    }

    private final TradingDayClock clock;
    private final Orders orders;
    private final Alerts alerts;
    private final String strategyId;
    private VolRevConfig config;
    private final Map<String, Chain> chains = new LinkedHashMap<>();
    private final Map<String, Chain> byInstrument = new HashMap<>();
    private final Set<String> unknown = new HashSet<>();
    private final Map<Long, Pending> pending = new HashMap<>();
    private long nextLotId = 1;
    private boolean openBlocked;
    private boolean lossLatched;
    /** The latest clock any input carried: fills are handled on it, not on the wall clock. */
    private long nowMs = Long.MIN_VALUE;

    VolRevEngine(String strategyId, VolRevConfig config, List<ChainSpec> specs, TradingDayClock clock,
                 Orders orders, Alerts alerts) {
        this.strategyId = strategyId;
        this.config = config;
        this.clock = clock;
        this.orders = orders;
        this.alerts = alerts;
        Map<String, VolRevConfig.Mode> modes = new HashMap<>();
        for (VolRevConfig.Chain chain : config.chains()) modes.put(chain.underlying(), chain.mode());
        for (ChainSpec spec : specs) {
            Chain chain = new Chain(spec, modes.getOrDefault(spec.underlying(), VolRevConfig.Mode.ACTIVE));
            chains.put(spec.underlying(), chain);
            byInstrument.put(spec.underlying(), chain);
        }
    }

    /** The chain of an instrument: its futures, or an option whose id names the futures and a strike. */
    private Chain chainOf(String instrumentId) {
        Chain known = byInstrument.get(instrumentId);
        if (known != null || unknown.contains(instrumentId)) return known;
        for (Chain chain : chains.values()) {
            OptionTerm term = optionTerm(instrumentId, chain.spec.underlying());
            if (term != null) {
                chain.options.put(instrumentId, term);
                byInstrument.put(instrumentId, chain);
                return chain;
            }
        }
        unknown.add(instrumentId);
        return null;
    }

    /** Whether the strategy trades this instrument; the runner filters the feed with it. */
    boolean tracks(String instrumentId) {
        return chainOf(instrumentId) != null;
    }

    // ------------------------------------------------------------------ inputs

    /** New trading parameters; the chain list itself needs a restart (the runner checks). */
    void setConfig(VolRevConfig next) {
        this.config = next;
        for (VolRevConfig.Chain chain : next.chains()) {
            Chain known = chains.get(chain.underlying());
            if (known != null) known.mode = chain.mode();
        }
    }

    /** Blocks new entries (a startup reconciliation found the venue disagreeing with the state file). */
    void blockOpens(boolean blocked) {
        this.openBlocked = blocked;
    }

    void onCenter(String underlying, SurfaceCenter.View view) {
        Chain chain = chains.get(underlying);
        if (chain != null && view != null) chain.view = view;
    }

    /** The futures' previous settlement price of {@code day}: the anchor of that day's fixed pool. */
    void onPoolAnchor(String underlying, LocalDate day, double s0) {
        Chain chain = chains.get(underlying);
        if (chain != null && day != null && s0 > 0) chain.anchors.put(day, s0);
    }

    void onQuote(String instrumentId, double bid, double ask, long nowMs) {
        Chain chain = chainOf(instrumentId);
        if (chain == null) return;
        this.nowMs = Math.max(this.nowMs, nowMs);
        roll(chain, nowMs);
        Quote quote = new Quote(bid, ask, nowMs);
        if (instrumentId.equals(chain.spec.underlying())) {
            chain.futures = quote;
            if (!chain.dayOpened) {
                chain.dayOpened = true;
                for (Lot lot : chain.lots) lot.nextCheckMs = nowMs + config.checkEveryMs();
            }
            chain.ticksToday++;
            if (chain.hasPositions() && live(chain, nowMs)) hedge(chain, nowMs);
            return;
        }
        chain.quotes.put(instrumentId, quote);
        chain.ticksToday++;
        boolean held = false;
        for (Lot lot : chain.lots) {
            if (lot.code.equals(instrumentId)) {
                held = true;
                break;
            }
        }
        if (held) refreshMarkIv(chain, instrumentId, nowMs);
        // inside the opening delay, quotes only update the book and the marks: retries and exits wait
        if (!live(chain, nowMs)) return;
        if (held) {
            for (Lot lot : List.copyOf(chain.lots)) {
                if (!lot.code.equals(instrumentId) || lot.pendingOrder != 0) continue;
                if (lot.retryExit) {
                    lot.retryExit = false;
                    if (exitDue(chain, lot, nowMs)) sendExit(chain, lot, nowMs);
                } else if (lot.awaitQuote && !tooWide(quote)) {
                    lot.awaitQuote = false;
                    lot.nextCheckMs = nowMs + config.checkEveryMs();
                    if (exitDue(chain, lot, nowMs)) sendExit(chain, lot, nowMs);
                }
            }
        }
        Integer retry = chain.retryEntry.remove(instrumentId);
        if (retry != null) retryEntry(chain, instrumentId, retry, nowMs);
        if (chain.hasPositions()) hedge(chain, nowMs);
    }

    /** Sampling frames, exit checks and the day boundary; called at least every {@code sampleMs}. */
    void onTimer(long nowMs) {
        this.nowMs = Math.max(this.nowMs, nowMs);
        for (Chain chain : chains.values()) {
            roll(chain, nowMs);
            if (chain.lastFrameMs == Long.MIN_VALUE || nowMs - chain.lastFrameMs >= config.sampleMs()) {
                chain.lastFrameMs = nowMs;
                frame(chain, nowMs);
            }
            // an exit due inside the opening delay is checked on the first timer after it
            boolean live = live(chain, nowMs);
            for (Lot lot : List.copyOf(chain.lots)) {
                if (!live || lot.pendingOrder != 0 || lot.awaitQuote || nowMs < lot.nextCheckMs) continue;
                // keep the lot's own 30 s grid (research schedules check events at fixed offsets)
                long every = Math.max(1, config.checkEveryMs());
                lot.nextCheckMs += ((nowMs - lot.nextCheckMs) / every + 1) * every;
                Quote quote = chain.quotes.get(lot.code);
                if (quote != null && inPool(chain, lot.strike) && tooWide(quote)) {
                    lot.awaitQuote = true;
                } else if (exitDue(chain, lot, nowMs)) {
                    sendExit(chain, lot, nowMs);
                }
            }
        }
        checkLoss(nowMs);
    }

    void onTrade(long clientOrderId, String instrumentId, Side side, double price, int qty, double fee) {
        Pending order = pending.get(clientOrderId);
        if (order == null) {
            alerts.alert("VOLREV_UNKNOWN_FILL", instrumentId, "fill of an order this strategy does not track: id="
                + clientOrderId + " " + side + " " + qty + "@" + price);
            return;
        }
        Chain chain = order.chain;
        int fill = Math.min(qty, order.qty - order.filled);
        if (fill <= 0) return;
        order.filled += fill;
        chain.fees += fee;
        switch (order.kind) {
            case ENTRY -> applyEntry(chain, order, price, fill);
            case EXIT -> applyExit(chain, order, price, fill);
            case HEDGE -> applyFutures(chain, order, price, fill);
        }
        finishIfDone(order);
        if (live(chain, nowMs)) hedge(chain, nowMs);
    }

    void onOrderStatus(long clientOrderId, String status, int filledQty) {
        Pending order = pending.get(clientOrderId);
        if (order == null || !terminal(status)) return;
        order.terminalFilled = Math.max(0, filledQty);
        finishIfDone(order);
    }

    // ------------------------------------------------------------------ outputs

    /** Every chain's period PnL, keyed by underlying. */
    Map<String, Totals> periodTotals(long nowMs) {
        Map<String, Totals> out = new LinkedHashMap<>();
        for (Chain chain : chains.values()) out.put(chain.spec.underlying(), totals(chain, nowMs));
        return out;
    }

    /** The strategy group's PnL: every period that has not ended. */
    Totals groupTotals(long nowMs) {
        Totals sum = new Totals(0, 0, 0, true);
        for (Chain chain : chains.values()) {
            if (periodEnded(chain)) continue;
            sum = sum.plus(totals(chain, nowMs));
        }
        return sum;
    }

    /** Net position per instrument as the strategy books it. */
    Map<String, Integer> positions() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Chain chain : chains.values()) {
            for (Lot lot : chain.lots) out.merge(lot.code, lot.side * lot.qty, Integer::sum);
            if (chain.futNet != 0) out.merge(chain.spec.underlying(), chain.futNet, Integer::sum);
        }
        out.values().removeIf(value -> value == 0);
        return out;
    }

    /** Average entry price per instrument, for the position stream. */
    Map<String, Double> averagePrices() {
        Map<String, double[]> sums = new HashMap<>();
        for (Chain chain : chains.values()) {
            for (Lot lot : chain.lots) {
                double[] sum = sums.computeIfAbsent(lot.code, key -> new double[2]);
                sum[0] += lot.entryPx * lot.qty;
                sum[1] += lot.qty;
            }
            if (chain.futNet != 0) sums.put(chain.spec.underlying(), new double[] {chain.futAvg, 1});
        }
        Map<String, Double> out = new HashMap<>();
        sums.forEach((key, sum) -> out.put(key, sum[1] > 0 ? sum[0] / sum[1] : 0));
        return out;
    }

    boolean lossLatched() {
        return lossLatched;
    }

    // ------------------------------------------------------------------ state

    record LotState(long id, String code, boolean call, double strike, int side, int qty, double entryPx,
                    String entryDay, double entryIv, long nextCheckMs) {
    }

    record ChainState(String underlying, String periodStart, double realized, double fees, int futNet,
                      double futAvg, String tradingDay, boolean expired, List<LotState> lots,
                      List<String> disarmedBuy, List<String> disarmedSell) {
    }

    record State(int version, long nextLotId, boolean lossLatched, List<ChainState> chains) {
        static final int VERSION = 1;
    }

    State snapshot() {
        List<ChainState> out = new ArrayList<>();
        for (Chain chain : chains.values()) {
            List<LotState> lots = new ArrayList<>();
            for (Lot lot : chain.lots) {
                lots.add(new LotState(lot.id, lot.code, lot.call, lot.strike, lot.side, lot.qty, lot.entryPx,
                    text(lot.entryDay), lot.entryIv, lot.nextCheckMs));
            }
            out.add(new ChainState(chain.spec.underlying(), text(chain.periodStart), chain.realized, chain.fees,
                chain.futNet, chain.futAvg, text(chain.tradingDay), chain.expired, lots,
                List.copyOf(chain.disarmedBuy), List.copyOf(chain.disarmedSell)));
        }
        return new State(State.VERSION, nextLotId, lossLatched, out);
    }

    void restore(State state) {
        if (state == null) return;
        if (state.version() != State.VERSION) {
            throw new IllegalStateException("strategy state version " + state.version()
                + " is not " + State.VERSION + "; delete the state file only after flattening the account");
        }
        nextLotId = Math.max(nextLotId, state.nextLotId());
        lossLatched = state.lossLatched();
        for (ChainState saved : state.chains()) {
            Chain chain = chains.get(saved.underlying());
            if (chain == null) {
                if (!saved.lots().isEmpty() || saved.futNet() != 0) {
                    throw new IllegalStateException("state holds positions of chain " + saved.underlying()
                        + " that is not configured; keep it in volReversion.chains until it is flat");
                }
                continue;
            }
            chain.periodStart = date(saved.periodStart());
            chain.realized = saved.realized();
            chain.fees = saved.fees();
            chain.futNet = saved.futNet();
            chain.futAvg = saved.futAvg();
            chain.tradingDay = date(saved.tradingDay());
            chain.expired = saved.expired();
            for (LotState lot : saved.lots()) {
                chain.options.put(lot.code(), new OptionTerm(lot.code(), lot.call(), lot.strike()));
                byInstrument.put(lot.code(), chain);
                chain.lots.add(new Lot(lot.id(), lot.code(), lot.call(), lot.strike(), lot.side(), lot.qty(),
                    lot.entryPx(), date(lot.entryDay()), lot.entryIv(), lot.nextCheckMs()));
            }
            chain.disarmedBuy.addAll(saved.disarmedBuy());
            chain.disarmedSell.addAll(saved.disarmedSell());
        }
    }

    // ------------------------------------------------------------------ day boundary and expiry

    private void roll(Chain chain, long nowMs) {
        LocalDate day = clock.tradingDayOf(local(nowMs));
        if (day == null || day.equals(chain.tradingDay)) return;
        LocalDate previous = chain.tradingDay;
        if (previous != null && previous.isAfter(day)) return;
        chain.tradingDay = day;
        chain.ticksToday = 0;
        chain.disarmedBuy.clear();
        chain.disarmedSell.clear();
        chain.retryEntry.clear();
        chain.robustHs.clear();
        chain.s0Warned = false;
        chain.anchors.keySet().removeIf(anchorDay -> anchorDay.isBefore(day));
        // the first trading day after the expiry day: the exchange has exercised or abandoned them
        if (!chain.expired && day.isAfter(chain.spec.optionExpiry())) settleExpiry(chain);
        // a quote of the previous session is not on the book any more: never decide or trade on it
        chain.quotes.clear();
        chain.futures = null;
        // carried lots are checked from the day's first futures quote on, as the research does
        chain.dayOpened = false;
        for (Lot lot : chain.lots) {
            lot.nextCheckMs = Long.MAX_VALUE;
            lot.awaitQuote = false;
        }
    }

    /**
     * The options expired at the exchange: book them at intrinsic value against
     * the last futures mid, and the futures hedge at the same price, as the
     * research does with the settlement price. The venue's exercise leaves
     * futures positions the strategy no longer books; an operator reconciles them.
     */
    /**
     * Settles a chain whose expiry day has closed. Live, the next trading day's roll does it;
     * a replay that ends on the expiry day calls it after the last quote.
     */
    void settleExpired(String underlying) {
        Chain chain = chains.get(underlying);
        if (chain != null && !chain.expired && chain.tradingDay != null
            && !chain.tradingDay.isBefore(chain.spec.optionExpiry())) {
            settleExpiry(chain);
        }
    }

    private void settleExpiry(Chain chain) {
        chain.expired = true;
        double forward = chain.futures != null && chain.futures.twoSided() ? chain.futures.mid() : Double.NaN;
        if (!Double.isFinite(forward)) {
            alerts.alert("VOLREV_EXPIRY_NO_PRICE", chain.spec.underlying(),
                "options of " + chain.spec.underlying() + " expired with no futures price; "
                    + chain.lots.size() + " lots stay booked at entry, reconcile by hand");
            return;
        }
        for (Lot lot : chain.lots) {
            double intrinsic = lot.call ? Math.max(forward - lot.strike, 0) : Math.max(lot.strike - forward, 0);
            chain.realized += lot.side * (intrinsic - lot.entryPx) * lot.qty * chain.spec.optionMultiplier();
        }
        chain.lots.clear();
        chain.markIv.clear();
        if (chain.futNet != 0) {
            chain.realized += (forward - chain.futAvg) * chain.futNet * chain.spec.futuresMultiplier();
            chain.futNet = 0;
        }
        alerts.alert("VOLREV_EXPIRED", chain.spec.underlying(), "options of " + chain.spec.underlying()
            + " expired and were settled at " + forward + "; reconcile the exercised futures positions by hand");
    }

    private boolean periodEnded(Chain chain) {
        return chain.expired && chain.lots.isEmpty() && chain.futNet == 0;
    }

    // ------------------------------------------------------------------ signals

    private boolean opensAllowed(Chain chain) {
        if (openBlocked || chain.expired || chain.mode != VolRevConfig.Mode.ACTIVE) return false;
        if (config.noOpenDays() > 0) {
            int days = clock.tradingDaysBetween(chain.tradingDay, chain.spec.optionExpiry());
            if (days < 0 || days <= config.noOpenDays()) return false;
        }
        return true;
    }

    /**
     * Inside a continuous phase and past its first {@code phaseStartDelaySec}: after every
     * open and every break (night, 09:00, 10:30, 13:30) the strategy waits before it trades.
     */
    private boolean live(Chain chain, long nowMs) {
        long since = TradingSessions.sinceContinuousStart(chain.spec.phases(), local(nowMs).toLocalTime());
        return since >= 0 && since >= config.phaseStartDelayMs();
    }

    /**
     * The centre may be used only once a frame of the current trading day exists: the last frame
     * of the previous session carries its own tau and forward, and after the overnight gap it
     * would trade the open against yesterday's curve (research evaluates each day on its own frames).
     */
    private boolean viewUsable(Chain chain) {
        SurfaceCenter.View view = chain.view;
        return view != null && view.center() != null && view.profile() != null
            && view.tradingDay() != null && view.tradingDay().equals(chain.tradingDay)
            && (!config.requireWarmCenter() || view.warm());
    }

    private boolean inPool(Chain chain, double strike) {
        double s0 = chain.s0();
        if (!(s0 > 0)) return false;
        return strike >= s0 * (1 - config.poolPct()) && strike <= s0 * (1 + config.poolPct());
    }

    private void frame(Chain chain, long nowMs) {
        if (chain.tradingDay == null || chain.ticksToday < config.warmupTicks() || !viewUsable(chain)) return;
        double forward = chain.forward(nowMs);
        double tau = chain.tau();
        if (!(forward > 0) || !(tau > 0)) return;
        List<String> codes = new ArrayList<>();
        List<double[]> rows = new ArrayList<>(); // strike, lnk, ivBid, ivAsk, bid, ask
        for (Map.Entry<String, Quote> entry : chain.quotes.entrySet()) {
            OptionTerm term = chain.options.get(entry.getKey());
            Quote quote = entry.getValue();
            if (term == null || !quote.twoSided()) continue;
            double k = term.strike() / forward;
            if (k < config.minK() || k > config.maxK()) continue;
            double mid = quote.mid();
            if (!(mid > 0) || (quote.ask() - quote.bid()) / mid > config.maxSpreadRel()) continue;
            double ivBid = ResearchIv.solve(quote.bid(), forward, term.strike(), tau, term.call());
            double ivAsk = ResearchIv.solve(quote.ask(), forward, term.strike(), tau, term.call());
            if (!ivOk(ivBid) || !ivOk(ivAsk)) continue;
            double lnk = Math.log(k);
            if (!CenterBand.inRange(lnk)) continue;
            codes.add(entry.getKey());
            rows.add(new double[] {term.strike(), lnk, ivBid, ivAsk, quote.bid(), quote.ask()});
        }
        if (rows.isEmpty()) return;
        double sq = Math.sqrt(Math.max(tau, 1e-12));
        double[] x = new double[rows.size()];
        double[] hs = new double[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            x[i] = rows.get(i)[1] / sq;
            hs[i] = 0.5 * (rows.get(i)[3] - rows.get(i)[2]);
        }
        double[] robust = HalfSpread.robust(x, hs, config.hsNeighborhood());
        boolean opens = opensAllowed(chain);
        // inside the opening delay the crossing gates are left as they are, so a signal that
        // already holds when the delay ends fires then, as on a fresh start
        boolean live = live(chain, nowMs);
        if (opens && !(chain.s0() > 0) && !chain.s0Warned) {
            chain.s0Warned = true;
            alerts.alert("VOLREV_NO_POOL", chain.spec.underlying(), "no previous settlement price of "
                + chain.spec.underlying() + " for " + chain.tradingDay + ": no new positions today");
        }
        for (int i = 0; i < rows.size(); i++) {
            String code = codes.get(i);
            double[] row = rows.get(i);
            chain.robustHs.put(code, robust[i]);
            if (!live) continue;
            double cen = CenterBand.centerAt(chain.view.center(), row[1]);
            double theta = theta(chain, tau, row[1], robust[i]);
            if (!Double.isFinite(cen) || !Double.isFinite(theta)) continue;
            double excBuy = (cen - row[3]) - theta;
            double excSell = (row[2] - cen) - theta;
            if (crossed(chain.disarmedBuy, code, excBuy, theta)) entry(chain, code, +1, nowMs, opens, row[3]);
            if (crossed(chain.disarmedSell, code, excSell, theta)) entry(chain, code, -1, nowMs, opens, row[2]);
        }
    }

    /**
     * Research {@code _first_crossing}: fires the first time excess exceeds
     * min_excess, then stays quiet until the raw excess falls to -rearm x theta.
     */
    private boolean crossed(Set<String> disarmed, String code, double excess, double theta) {
        if (!disarmed.contains(code)) {
            if (excess > config.minExcess()) {
                disarmed.add(code);
                return true;
            }
            return false;
        }
        if (excess <= -theta * config.rearmFrac()) disarmed.remove(code);
        return false;
    }

    private double theta(Chain chain, double tau, double lnk, double halfSpread) {
        SurfaceCenter.View view = chain.view;
        double thetaC = CenterBand.thetaC(view.center(), view.profile(), view.forward(), tau,
            chain.spec.optionTick(), lnk);
        return thetaC + config.spreadMult() * halfSpread;
    }

    private boolean ivOk(double iv) {
        return Double.isFinite(iv) && iv >= config.minIv() && iv <= config.maxIv();
    }

    private void entry(Chain chain, String code, int side, long nowMs, boolean opens, double iv) {
        if (!opens) return;
        OptionTerm term = chain.options.get(code);
        Quote quote = chain.quotes.get(code);
        if (term == null || quote == null || !inPool(chain, term.strike())) return;
        if (nowMs - quote.atMs() > config.maxQuoteAgeMs()) return;
        int qty = entryQty(chain, code);
        if (qty <= 0) return;
        double price = side > 0 ? quote.ask() : quote.bid();
        send(chain, Kind.ENTRY, code, side, qty, offset(chain.lotsNet(code), side), price, null, iv);
    }

    private int entryQty(Chain chain, String code) {
        for (Pending order : pending.values()) {
            if (order.kind == Kind.ENTRY && order.code.equals(code)) return 0;
        }
        int inCode = chain.lotsIn(code);
        int total = 0;
        for (Chain other : chains.values()) for (Lot lot : other.lots) total += lot.qty;
        for (Pending order : pending.values()) if (order.kind == Kind.ENTRY) total += order.qty - order.filled;
        int room = Math.min(config.maxLotsPerContract() - inCode, config.maxLotsTotal() - total);
        return Math.min(config.lotQty(), room);
    }

    /** An entry whose FAK came back short: try again on this tick if the signal still holds. */
    private void retryEntry(Chain chain, String code, int side, long nowMs) {
        if (!opensAllowed(chain) || !viewUsable(chain)) return;
        OptionTerm term = chain.options.get(code);
        Quote quote = chain.quotes.get(code);
        double forward = chain.forward(nowMs);
        double tau = chain.tau();
        if (term == null || quote == null || !quote.twoSided() || !(forward > 0) || !(tau > 0)) return;
        double mid = quote.mid();
        if ((quote.ask() - quote.bid()) / mid > config.maxSpreadRel()) return;
        double ivBid = ResearchIv.solve(quote.bid(), forward, term.strike(), tau, term.call());
        double ivAsk = ResearchIv.solve(quote.ask(), forward, term.strike(), tau, term.call());
        if (!ivOk(ivBid) || !ivOk(ivAsk)) return;
        double lnk = Math.log(term.strike() / forward);
        if (!CenterBand.inRange(lnk)) return;
        Double robust = chain.robustHs.get(code);
        double hs = robust != null ? robust : 0.5 * (ivAsk - ivBid);
        double cen = CenterBand.centerAt(chain.view.center(), lnk);
        double theta = theta(chain, tau, lnk, hs);
        double excess = side > 0 ? (cen - ivAsk) - theta : (ivBid - cen) - theta;
        if (excess > config.minExcess()) entry(chain, code, side, nowMs, true, side > 0 ? ivAsk : ivBid);
    }

    // ------------------------------------------------------------------ exits

    /** The book is too wide to exit on (research {@code _next_ok_ms}). */
    private boolean tooWide(Quote quote) {
        double mid = quote.mid();
        return !quote.twoSided() || !(mid > 0) || (quote.ask() - quote.bid()) / mid > config.maxSpreadRel();
    }

    /** Research's 30 s check: the tradable side's IV is back at the centre. */
    private boolean exitDue(Chain chain, Lot lot, long nowMs) {
        if (chain.expired || !inPool(chain, lot.strike) || !viewUsable(chain)) return false;
        Quote quote = chain.quotes.get(lot.code);
        double forward = chain.forward(nowMs);
        double tau = chain.tau();
        if (quote == null || !quote.twoSided() || !(forward > 0) || !(tau > 0)) return false;
        double mid = quote.mid();
        if (!(mid > 0) || (quote.ask() - quote.bid()) / mid > config.maxSpreadRel()) return false;
        double lnk = Math.log(lot.strike / forward);
        if (!CenterBand.inRange(lnk)) return false;
        double ivMid = ResearchIv.solve(mid, forward, lot.strike, tau, lot.call);
        if (!Double.isFinite(ivMid)) return false;
        double ivBid = ResearchIv.solve(quote.bid(), forward, lot.strike, tau, lot.call);
        double ivAsk = ResearchIv.solve(quote.ask(), forward, lot.strike, tau, lot.call);
        double hs = Double.isFinite(ivBid) && Double.isFinite(ivAsk) ? 0.5 * (ivAsk - ivBid) : 0.0;
        double cen = CenterBand.centerAt(chain.view.center(), lnk);
        double theta = theta(chain, tau, lnk, hs);
        if (!Double.isFinite(cen) || !Double.isFinite(theta) || theta <= 0) return false;
        double ivSide = lot.side > 0 ? ivBid : ivAsk;
        if (!Double.isFinite(ivSide)) return false;
        double dev = ivSide - cen;
        return lot.side > 0 ? dev >= -config.exitFrac() * theta : dev <= config.exitFrac() * theta;
    }

    private void sendExit(Chain chain, Lot lot, long nowMs) {
        Quote quote = chain.quotes.get(lot.code);
        if (quote == null || !quote.twoSided()) return;
        double price = lot.side > 0 ? quote.bid() : quote.ask();
        long id = send(chain, Kind.EXIT, lot.code, -lot.side, lot.qty, offset(chain.lotsNet(lot.code), -lot.side),
            price, lot, Double.NaN);
        if (id > 0) lot.pendingOrder = id;
    }

    // ------------------------------------------------------------------ hedge

    private void refreshMarkIv(Chain chain, String code, long nowMs) {
        Quote quote = chain.quotes.get(code);
        OptionTerm term = chain.options.get(code);
        double forward = chain.forward(nowMs);
        double tau = chain.tau();
        if (quote == null || term == null || !quote.twoSided() || !(forward > 0) || !(tau > 0)) return;
        double iv = ResearchIv.solve(quote.mid(), forward, term.strike(), tau, term.call());
        if (Double.isFinite(iv) && iv > 0) chain.markIv.put(code, iv);
    }

    /** Option delta of the chain in futures lots, plus the futures held. */
    double chainDelta(Chain chain, double forward) {
        double tau = chain.tau();
        double ratio = chain.spec.optionMultiplier() / chain.spec.futuresMultiplier();
        double delta = chain.futNet;
        for (Lot lot : chain.lots) {
            double iv = chain.markIv.getOrDefault(lot.code, lot.entryIv);
            double d = tau > 0 && iv > 0
                ? OptionPricing.greeks(forward, lot.strike, tau, 0, iv, lot.call).delta()
                : (lot.call ? (forward > lot.strike ? 1 : 0) : (forward < lot.strike ? -1 : 0));
            delta += lot.side * lot.qty * d * ratio;
        }
        return delta;
    }

    /**
     * Research {@code hedge_order_qty(mode="round")}: past the threshold, trade the
     * futures to the nearest whole lot. One order at a time; a short FAK is
     * picked up again by the next tick.
     */
    private void hedge(Chain chain, long nowMs) {
        if (chain.expired || chain.pendingHedge != 0) return;
        double forward = chain.forward(nowMs);
        if (!(forward > 0)) return;
        double total = chainDelta(chain, forward);
        if (Math.abs(total) <= config.hedgeThreshold()) return;
        int qty = (int) Math.floor(Math.abs(total) + 0.5);
        if (qty < 1) return;
        int side = total > 0 ? -1 : +1;
        String offset = offset(chain.futNet, side);
        // a close never exceeds the position: the rest opens on the next tick
        if ("CLOSE".equals(offset)) qty = Math.min(qty, Math.abs(chain.futNet));
        double price = side > 0 ? chain.futures.ask() : chain.futures.bid();
        long id = send(chain, Kind.HEDGE, chain.spec.underlying(), side, qty, offset, price, null, Double.NaN);
        if (id > 0) chain.pendingHedge = id;
    }

    // ------------------------------------------------------------------ orders and fills

    /**
     * Open or close, from the strategy's own position, as the C++ strategies do:
     * against the position it closes, with it or from flat it opens. Which
     * close (today or yesterday) the venue needs is the ORS's business.
     */
    static String offset(int position, int side) {
        return position != 0 && Integer.signum(position) != side ? "CLOSE" : "OPEN";
    }

    private long send(Chain chain, Kind kind, String code, int side, int qty, String offset, double price,
                      Lot lot, double iv) {
        Side orderSide = side > 0 ? Side.BUY : Side.SELL;
        double aligned = orders.alignPrice(code, orderSide, price);
        try {
            long id = orders.submit(new OrderIntent(strategyId, code, orderSide, aligned, qty, false,
                TimeInForce.FAK, offset));
            pending.put(id, new Pending(id, kind, chain, code, side, qty, offset, lot, iv));
            return id;
        } catch (Exception ex) {
            alerts.alert("VOLREV_ORDER_REJECTED", code, kind + " " + orderSide + " " + qty + "@" + aligned
                + " " + offset + " rejected: " + ex.getMessage());
            return 0;
        }
    }

    private void applyEntry(Chain chain, Pending order, double price, int fill) {
        OptionTerm term = chain.options.get(order.code);
        if (chain.periodStart == null) chain.periodStart = chain.tradingDay;
        Lot existing = null;
        for (Lot lot : chain.lots) {
            if (lot.code.equals(order.code) && lot.side == order.side && lot.entryDay != null
                && lot.entryDay.equals(chain.tradingDay)) {
                existing = lot;
                break;
            }
        }
        if (existing != null) {
            existing.entryPx = (existing.entryPx * existing.qty + price * fill) / (existing.qty + fill);
            existing.qty += fill;
            return;
        }
        long now = nowMs;
        Lot lot = new Lot(nextLotId++, order.code, term.call(), term.strike(), order.side, fill, price,
            chain.tradingDay, Double.isFinite(order.entryIv) ? order.entryIv : 0.3, now + config.checkEveryMs());
        chain.lots.add(lot);
        if (Double.isFinite(order.entryIv)) chain.markIv.putIfAbsent(order.code, order.entryIv);
    }

    private void applyExit(Chain chain, Pending order, double price, int fill) {
        Lot lot = order.lot;
        chain.realized += lot.side * (price - lot.entryPx) * fill * chain.spec.optionMultiplier();
        lot.qty -= fill;
        if (lot.qty <= 0) {
            chain.lots.remove(lot);
            boolean stillHeld = false;
            for (Lot other : chain.lots) if (other.code.equals(lot.code)) stillHeld = true;
            if (!stillHeld) chain.markIv.remove(lot.code);
        }
    }

    private void applyFutures(Chain chain, Pending order, double price, int fill) {
        if (chain.periodStart == null) chain.periodStart = chain.tradingDay;
        int signed = order.side * fill;
        int before = chain.futNet;
        if (before == 0 || Integer.signum(before) == Integer.signum(signed)) {
            chain.futAvg = (chain.futAvg * Math.abs(before) + price * fill) / (Math.abs(before) + fill);
            chain.futNet = before + signed;
        } else {
            int closing = Math.min(fill, Math.abs(before));
            chain.realized += Integer.signum(before) * (price - chain.futAvg) * closing
                * chain.spec.futuresMultiplier();
            chain.futNet = before + signed;
            int opening = fill - closing;
            if (opening > 0) chain.futAvg = price;
            if (chain.futNet == 0) chain.futAvg = 0;
        }
    }

    private void finishIfDone(Pending order) {
        if (order.terminalFilled < 0 || order.filled < order.terminalFilled) return;
        pending.remove(order.id);
        Chain chain = order.chain;
        switch (order.kind) {
            case ENTRY -> {
                if (order.filled < order.qty) chain.retryEntry.put(order.code, order.side);
            }
            case EXIT -> {
                Lot lot = order.lot;
                lot.pendingOrder = 0;
                if (chain.lots.contains(lot)) lot.retryExit = true;
            }
            case HEDGE -> chain.pendingHedge = 0;
        }
    }

    private static boolean terminal(String status) {
        if (status == null) return false;
        return switch (status.toUpperCase()) {
            case "FILLED", "CANCELED", "CANCELLED", "REJECTED", "SEND_FAILED", "EXPIRED" -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ PnL

    private Totals totals(Chain chain, long nowMs) {
        double forward = chain.futures != null && chain.futures.twoSided() ? chain.futures.mid() : Double.NaN;
        double tau = chain.tau();
        double unrealized = 0;
        boolean marked = true;
        for (Lot lot : chain.lots) {
            double mark = optionMark(chain, lot, forward, tau);
            if (!Double.isFinite(mark)) {
                marked = false;
                continue;
            }
            unrealized += lot.side * (mark - lot.entryPx) * lot.qty * chain.spec.optionMultiplier();
        }
        if (chain.futNet != 0) {
            if (Double.isFinite(forward)) {
                unrealized += (forward - chain.futAvg) * chain.futNet * chain.spec.futuresMultiplier();
            } else {
                marked = false;
            }
        }
        return new Totals(chain.realized, unrealized, chain.fees, marked);
    }

    /** Mid; without a two-sided quote the centre's Black-76 price; without a centre the intrinsic value. */
    private static double optionMark(Chain chain, Lot lot, double forward, double tau) {
        Quote quote = chain.quotes.get(lot.code);
        if (quote != null && quote.twoSided()) return quote.mid();
        if (!Double.isFinite(forward)) return Double.NaN;
        if (chain.view != null && chain.view.center() != null && tau > 0) {
            double lnk = Math.log(lot.strike / forward);
            if (CenterBand.inRange(lnk)) {
                double iv = CenterBand.centerAt(chain.view.center(), lnk);
                if (Double.isFinite(iv) && iv > 0) return OptionPricing.price(forward, lot.strike, tau, 0, iv, lot.call);
            }
        }
        return lot.call ? Math.max(forward - lot.strike, 0) : Math.max(lot.strike - forward, 0);
    }

    private void checkLoss(long nowMs) {
        double maxLoss = config.maxLoss();
        if (!(maxLoss > 0)) {
            lossLatched = false;
            return;
        }
        double pnl = groupTotals(nowMs).pnl();
        if (!lossLatched && pnl <= -maxLoss) {
            lossLatched = true;
            alerts.alert("VOLREV_MAX_LOSS", "", String.format("strategy group PnL %.2f reached the alert "
                + "threshold -%.2f (period-cumulative, realized - fees + unrealized)", pnl, maxLoss));
        } else if (lossLatched && pnl > -LOSS_REARM_SHARE * maxLoss) {
            lossLatched = false;
        }
    }

    // ------------------------------------------------------------------ helpers

    Chain chain(String underlying) {
        return chains.get(underlying);
    }

    Iterable<Chain> chains() {
        return chains.values();
    }

    int pendingCount() {
        return pending.size();
    }

    static LocalDateTime local(long epochMs) {
        return Instant.ofEpochMilli(epochMs).atZone(ZONE).toLocalDateTime();
    }

    private static String text(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static LocalDate date(String text) {
        return text == null || text.isBlank() ? null : LocalDate.parse(text);
    }
}
