package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.runtime.panel.center.CenterBand;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The strategy group of one option chain, as C++ {@code OptionManager}: what
 * its sub-strategies share. It holds the centre, the day's pool, the portfolio
 * delta summed over the option sub-strategies, the futures hedger and the
 * period ledger, and it runs the frame that evaluates every contract at once
 * (the robust half spread is cross-sectional).
 */
final class OptionManager {
    private final VolRevEngine engine;
    private final VolRevEngine.ChainSpec spec;
    VolRevConfig.Mode mode;
    int maxLots;
    /** Option sub-strategies, discovered from the feed: the instrument master need not list them all. */
    private final Map<String, OptionQuotingStrategy> legs = new HashMap<>();
    /** Sub-strategies quoted in the current session, in the order they first quoted. */
    private final Map<String, OptionQuotingStrategy> quoted = new HashMap<>();
    /** Sub-strategies holding lots, in the order they took their first one. */
    private final List<OptionQuotingStrategy> holders = new ArrayList<>();
    final HedgingStrategy hedger;
    // Keep receipt-time quotes so a delayed fill never uses a newer forward.
    private final ArrayDeque<VolRevEngine.Quote> forwards = new ArrayDeque<>();

    double fillIv(String instrument, double price, long atMs) {
        var term = VolRevEngine.optionTerm(instrument, spec.underlying());
        if (term == null) return Double.NaN;
        var iter = forwards.descendingIterator();
        while (iter.hasNext()) {
            var q = iter.next();
            if (q.atMs() > atMs) continue;
            if (!q.twoSided() || q.bid() > q.ask() || atMs - q.atMs() > VolRevEngine.FORWARD_MAX_AGE_MS)
                return Double.NaN;
            return ResearchIv.solve(price, q.mid(), term.strike(), tau(), term.call());
        }
        return Double.NaN;
    }
    private SurfaceCenter.View view;
    /** The frame {@link #view} came in; every sub-strategy prices with the same one. */
    private VolRevEngine.CentreUse centreUse;
    /** The centre service's latest instant C curve and when it arrived: what options are marked with. */
    private InstantCurveFrame instant;
    private long instantAtMs;
    private LocalDate tradingDay;
    private final Map<LocalDate, Double> anchors = new HashMap<>();
    private int ticksToday;
    private long lastFrameMs = Long.MIN_VALUE;
    /** When the centre service was last heard from for this chain, any frame; never before the first. */
    private long centreSeenMs = Long.MIN_VALUE;
    private boolean centreStaleWarned;
    /** The day's first futures quote has arrived: carried lots are checked from it on. */
    private boolean dayOpened;
    // period ledger
    private LocalDate periodStart;
    private double realized;
    private double fees;
    private boolean expired;
    private boolean s0Warned;

    OptionManager(VolRevEngine engine, VolRevEngine.ChainSpec spec, VolRevConfig.Mode mode) {
        this.engine = engine;
        this.spec = spec;
        this.mode = mode;
        this.hedger = new HedgingStrategy(this);
    }

    VolRevEngine engine() {
        return engine;
    }

    VolRevConfig config() {
        return engine.config();
    }

    VolRevEngine.ChainSpec spec() {
        return spec;
    }

    SurfaceCenter.View view() {
        return view;
    }

    LocalDate tradingDay() {
        return tradingDay;
    }

    boolean expired() {
        return expired;
    }

    /** The option sub-strategy of {@code term}, created on first sight. */
    OptionQuotingStrategy leg(VolRevEngine.OptionTerm term) {
        return legs.computeIfAbsent(term.id(), id -> {
            OptionQuotingStrategy leg = new OptionQuotingStrategy(this, term);
            leg.control = engine.controls().of(id);
            return leg;
        });
    }

    /** A new revision of the controls: every sub-strategy takes its own, unlisted ones the default. */
    void applyControls(LegControl.Controls controls, long nowMs) {
        for (OptionQuotingStrategy leg : legs.values()) leg.setControl(controls.of(leg.code()), nowMs);
    }

    /**
     * Status of the sub-strategies the desk shows: quoted this session, holding, or
     * under a control other than the default; by strike, calls first.
     */
    void legStatuses(List<VolRevEngine.LegStatus> out, long nowMs) {
        List<OptionQuotingStrategy> shown = new ArrayList<>();
        for (OptionQuotingStrategy leg : legs.values()) {
            if (quoted.containsKey(leg.code()) || !leg.lots.isEmpty() || leg.control != LegControl.DEFAULT) {
                shown.add(leg);
            }
        }
        shown.sort((a, b) -> a.term.strike() != b.term.strike() ? Double.compare(a.term.strike(), b.term.strike())
            : Boolean.compare(b.term.call(), a.term.call()));
        for (OptionQuotingStrategy leg : shown) {
            boolean pending = engine.entryPending(leg);
            for (OptionQuotingStrategy.Lot lot : leg.lots) pending |= lot.pendingOrder != 0;
            out.add(new VolRevEngine.LegStatus(leg.code(), spec.underlying(), leg.term.call(), leg.term.strike(),
                leg.control.mode().name(), leg.netpos(), pending, finite(leg.lastExcessBuy),
                finite(leg.lastExcessSell), leg.block(nowMs)));
        }
    }

    private static Double finite(double value) {
        return Double.isFinite(value) ? value : null;
    }

    void holding(OptionQuotingStrategy leg) {
        holders.add(leg);
    }

    void flat(OptionQuotingStrategy leg) {
        holders.remove(leg);
    }

    // ------------------------------------------------------------------ inputs

    void onCenter(SurfaceCenter.View next, VolRevEngine.CentreUse use) {
        view = next;
        centreUse = use;
    }

    void onInstantCurve(InstantCurveFrame frame, long nowMs) {
        instant = frame;
        instantAtMs = nowMs;
    }

    /** The instant curve options are priced with now, or null: none, no fit, or the service went quiet. */
    private InstantCurveFrame curve(long nowMs) {
        return instant != null && instant.hasCurve() && instant.tau() > 0
            && nowMs - instantAtMs <= VolRevEngine.INSTANT_MAX_AGE_MS ? instant : null;
    }

    VolRevEngine.CentreUse centreUse() {
        return centreUse;
    }

    /** A centre frame arrived, with or without a view: the centre service is alive. */
    void onCentreSeen(long nowMs) {
        centreSeenMs = Math.max(centreSeenMs, nowMs);
        centreStaleWarned = false;
    }

    /** The centre service was heard from at most {@code maxAgeMs} ago. */
    boolean centreFresh(long nowMs, long maxAgeMs) {
        return centreSeenMs != Long.MIN_VALUE && nowMs - centreSeenMs <= maxAgeMs;
    }

    void onPoolAnchor(LocalDate day, double s0) {
        anchors.put(day, s0);
    }

    void onQuote(String instrumentId, VolRevEngine.Quote quote, long nowMs) {
        if (instrumentId.equals(spec.underlying())) {
            hedger.quote = quote;
            forwards.addLast(quote);
            while (forwards.size() > 4096 || nowMs - forwards.getFirst().atMs() > VolRevEngine.FORWARD_MAX_AGE_MS)
                forwards.removeFirst();
            if (!dayOpened) {
                dayOpened = true;
                for (OptionQuotingStrategy leg : holders) {
                    for (OptionQuotingStrategy.Lot lot : leg.lots) lot.nextCheckMs = nowMs + config().checkEveryMs();
                }
            }
            ticksToday++;
            if (hasPositions() && live(nowMs)) hedger.hedge(nowMs);
            return;
        }
        OptionQuotingStrategy leg = legs.get(instrumentId);
        quoted.put(instrumentId, leg);
        ticksToday++;
        // inside the opening delay, quotes only update the book and the marks: retries and exits wait
        if (leg.onQuote(quote, nowMs) && hasPositions()) hedger.hedge(nowMs);
    }

    /** Sampling frames and exit checks; the engine calls it at least every {@code sampleMs}. */
    void onTimer(long nowMs) {
        roll(nowMs);
        // only while trading: the centre service stops with the feed after each session (15:10, 02:40)
        if (centreSeenMs != Long.MIN_VALUE && !centreStaleWarned && inContinuous(nowMs)
            && !centreFresh(nowMs, config().centreStaleOpenMs())) {
            centreStaleWarned = true;
            engine.alerts().alert("VOLREV_CENTRE_STALE", spec.underlying(), "no centre frame of "
                + spec.underlying() + " for " + (nowMs - centreSeenMs) / 1000 + " s: no new positions; exit checks stop after "
                + config().centreStaleExitMs() / 1000 + " s");
        }
        if (lastFrameMs == Long.MIN_VALUE || nowMs - lastFrameMs >= config().sampleMs()) {
            lastFrameMs = nowMs;
            frame(nowMs);
        }
        // an exit due inside the opening delay is checked on the first timer after it
        if (!live(nowMs)) return;
        for (OptionQuotingStrategy leg : List.copyOf(holders)) {
            for (OptionQuotingStrategy.Lot lot : List.copyOf(leg.lots)) {
                if (lot.pendingOrder != 0 || lot.awaitQuote || nowMs < lot.nextCheckMs) continue;
                leg.check(lot, nowMs);
            }
        }
    }

    // ------------------------------------------------------------------ shared state

    double s0() {
        Double value = tradingDay == null ? null : anchors.get(tradingDay);
        return value == null ? Double.NaN : value;
    }

    double forward(long nowMs) {
        VolRevEngine.Quote futures = hedger.quote;
        if (futures == null || !futures.twoSided() || nowMs - futures.atMs() > VolRevEngine.FORWARD_MAX_AGE_MS) {
            return Double.NaN;
        }
        return futures.mid();
    }

    double tau() {
        if (tradingDay == null) return 0;
        long days = ChronoUnit.DAYS.between(tradingDay, spec.optionExpiry()) + 1;
        return days <= 0 ? 0 : days / 365.0;
    }

    boolean hasPositions() {
        return !holders.isEmpty() || hedger.netpos != 0;
    }

    /** Portfolio delta in futures lots, as C++ {@code OptionManager::PortfolioDelta}: futures plus every leg. */
    double portfolioDelta(double forward) {
        double tau = tau();
        double ratio = spec.optionMultiplier() / spec.futuresMultiplier();
        double delta = hedger.netpos;
        for (OptionQuotingStrategy leg : holders) delta = leg.delta(forward, tau, ratio, delta);
        return delta;
    }

    void startPeriod() {
        if (periodStart == null) periodStart = tradingDay;
    }

    void book(double pnl) {
        realized += pnl;
    }

    void addFee(double fee) {
        fees += fee;
    }

    boolean opensAllowed() {
        if (engine.opensBlocked() || expired || mode != VolRevConfig.Mode.ACTIVE) return false;
        if (config().noOpenDays() > 0) {
            int days = engine.clock().tradingDaysBetween(tradingDay, spec.optionExpiry());
            if (days < 0 || days <= config().noOpenDays()) return false;
        }
        return true;
    }

    /**
     * Inside a continuous phase and past its first {@code phaseStartDelaySec}: after every
     * open and every break (night, 09:00, 10:30, 13:30) the strategy waits before it trades.
     */
    /** Inside a continuous trading phase of this chain, opening delay or not. */
    boolean inContinuous(long nowMs) {
        return TradingSessions.sinceContinuousStart(spec.phases(), VolRevEngine.local(nowMs).toLocalTime()) >= 0;
    }

    boolean live(long nowMs) {
        long since = TradingSessions.sinceContinuousStart(spec.phases(), VolRevEngine.local(nowMs).toLocalTime());
        return since >= 0 && since >= config().phaseStartDelayMs();
    }

    /**
     * The centre may be used only once a frame of the current trading day exists: the last frame
     * of the previous session carries its own tau and forward, and after the overnight gap it
     * would trade the open against yesterday's curve (research evaluates each day on its own frames).
     */
    boolean viewUsable() {
        return view != null && view.center() != null && view.profile() != null
            && view.tradingDay() != null && view.tradingDay().equals(tradingDay)
            && (!config().requireWarmCenter() || view.warm());
    }

    boolean inPool(double strike) {
        double s0 = s0();
        if (!(s0 > 0)) return false;
        return strike >= s0 * (1 - config().poolPct()) && strike <= s0 * (1 + config().poolPct());
    }

    /** The centre at one contract, the manual offset at its strike included (33 §5). */
    double centre(double lnk, double strike) {
        return view.centerAt(lnk, strike);
    }

    double theta(double tau, double lnk, double strike, double halfSpread) {
        double thetaC = CenterBand.thetaC(view.centerAt(lnk, strike), view.profile(), view.forward(), tau,
            spec.optionTick(), lnk);
        return thetaC + config().spreadMult() * halfSpread;
    }

    boolean ivOk(double iv) {
        return Double.isFinite(iv) && iv >= config().minIv() && iv <= config().maxIv();
    }

    /** The book is too wide to exit on (research {@code _next_ok_ms}). */
    boolean tooWide(VolRevEngine.Quote quote) {
        double mid = quote.mid();
        return !quote.twoSided() || !(mid > 0) || (quote.ask() - quote.bid()) / mid > config().maxSpreadRel();
    }

    // ------------------------------------------------------------------ frame

    private void frame(long nowMs) {
        if (tradingDay == null || ticksToday < config().warmupTicks() || !viewUsable()
            || !centreFresh(nowMs, config().centreStaleOpenMs())) return;
        double forward = forward(nowMs);
        double tau = tau();
        if (!(forward > 0) || !(tau > 0)) return;
        List<OptionQuotingStrategy> rowsOf = new ArrayList<>();
        List<double[]> rows = new ArrayList<>(); // lnk, ivBid, ivAsk
        for (OptionQuotingStrategy leg : quoted.values()) {
            VolRevEngine.Quote quote = leg.quote;
            if (!quote.twoSided()) continue;
            double strike = leg.term.strike();
            double k = strike / forward;
            if (k < config().minK() || k > config().maxK()) continue;
            double mid = quote.mid();
            if (!(mid > 0) || (quote.ask() - quote.bid()) / mid > config().maxSpreadRel()) continue;
            double ivBid = ResearchIv.solve(quote.bid(), forward, strike, tau, leg.term.call());
            double ivAsk = ResearchIv.solve(quote.ask(), forward, strike, tau, leg.term.call());
            if (!ivOk(ivBid) || !ivOk(ivAsk)) continue;
            double lnk = Math.log(k);
            if (!CenterBand.inRange(lnk)) continue;
            rowsOf.add(leg);
            rows.add(new double[] {lnk, ivBid, ivAsk});
        }
        if (rows.isEmpty()) return;
        double sq = Math.sqrt(Math.max(tau, 1e-12));
        double[] x = new double[rows.size()];
        double[] hs = new double[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            x[i] = rows.get(i)[0] / sq;
            hs[i] = 0.5 * (rows.get(i)[2] - rows.get(i)[1]);
        }
        double[] robust = HalfSpread.robust(x, hs, config().hsNeighborhood());
        boolean opens = opensAllowed();
        // inside the opening delay the crossing gates are left as they are, so a signal that
        // already holds when the delay ends fires then, as on a fresh start
        boolean live = live(nowMs);
        if (opens && !(s0() > 0) && !s0Warned) {
            s0Warned = true;
            engine.alerts().alert("VOLREV_NO_POOL", spec.underlying(), "no previous settlement price of "
                + spec.underlying() + " for " + tradingDay + ": no new positions today");
        }
        for (int i = 0; i < rows.size(); i++) {
            OptionQuotingStrategy leg = rowsOf.get(i);
            double[] row = rows.get(i);
            leg.robustHs = robust[i];
            if (live) leg.signal(row[0], row[1], row[2], tau, nowMs, opens);
        }
    }

    // ------------------------------------------------------------------ day boundary and expiry

    void roll(long nowMs) {
        LocalDate day = engine.clock().tradingDayOf(VolRevEngine.local(nowMs));
        if (day == null || day.equals(tradingDay)) return;
        LocalDate previous = tradingDay;
        if (previous != null && previous.isAfter(day)) return;
        tradingDay = day;
        ticksToday = 0;
        s0Warned = false;
        anchors.keySet().removeIf(anchorDay -> anchorDay.isBefore(day));
        // the first trading day after the expiry day: the exchange has exercised or abandoned them
        if (!expired && day.isAfter(spec.optionExpiry())) settleExpiry();
        // a quote of the previous session is not on the book any more: never decide or trade on it
        quoted.clear();
        for (OptionQuotingStrategy leg : legs.values()) leg.newDay();
        hedger.quote = null;
        dayOpened = false;
    }

    /**
     * The options expired at the exchange: book them at intrinsic value against
     * the last futures mid, and the futures hedge at the same price, as the
     * research does with the settlement price. The venue's exercise leaves
     * futures positions the strategy no longer books; an operator reconciles them.
     * Live, the next trading day's roll does it; a replay that ends on the expiry
     * day calls it after the last quote.
     */
    void settleExpiry() {
        expired = true;
        VolRevEngine.Quote futures = hedger.quote;
        double forward = futures != null && futures.twoSided() ? futures.mid() : Double.NaN;
        if (!Double.isFinite(forward)) {
            int lots = 0;
            for (OptionQuotingStrategy leg : holders) lots += leg.lots.size();
            engine.alerts().alert("VOLREV_EXPIRY_NO_PRICE", spec.underlying(),
                "options of " + spec.underlying() + " expired with no futures price; "
                    + lots + " lots stay booked at entry, reconcile by hand");
            return;
        }
        for (OptionQuotingStrategy leg : holders) {
            for (OptionQuotingStrategy.Lot lot : leg.lots) {
                double intrinsic = lot.call ? Math.max(forward - lot.strike, 0) : Math.max(lot.strike - forward, 0);
                realized += lot.side * (intrinsic - lot.entryPx) * lot.qty * spec.optionMultiplier();
            }
        }
        for (OptionQuotingStrategy leg : holders) leg.clearLots();
        holders.clear();
        if (hedger.netpos != 0) {
            realized += (forward - hedger.avgPx) * hedger.netpos * spec.futuresMultiplier();
            hedger.netpos = 0;
        }
        engine.alerts().alert("VOLREV_EXPIRED", spec.underlying(), "options of " + spec.underlying()
            + " expired and were settled at " + forward + "; reconcile the exercised futures positions by hand");
    }

    /** The expiry day has closed and the chain is not settled yet. */
    boolean expiryDayDone() {
        return !expired && tradingDay != null && !tradingDay.isBefore(spec.optionExpiry());
    }

    boolean periodEnded() {
        return expired && holders.isEmpty() && hedger.netpos == 0;
    }

    // ------------------------------------------------------------------ PnL

    /**
     * The period PnL. Options are marked at the Black-76 price of the instant C curve's vol, at the
     * current futures mid and the tau and rate that curve was solved with. Without a fresh curve, or
     * for a strike outside it, an option falls back to {@link #optionMark}, and is counted.
     */
    VolRevEngine.Totals totals(long nowMs) {
        VolRevEngine.Quote futures = hedger.quote;
        double forward = futures != null && futures.twoSided() ? futures.mid() : Double.NaN;
        double tau = tau();
        double unrealized = 0;
        double unrealizedMid = 0;
        boolean marked = true;
        int offCurve = 0;
        InstantCurveFrame curve = curve(nowMs);
        for (OptionQuotingStrategy leg : holders) {
            double onCurve = curveMark(curve, leg.term, forward);
            if (!Double.isFinite(onCurve)) offCurve++;
            for (OptionQuotingStrategy.Lot lot : leg.lots) {
                double mid = optionMark(leg, lot, forward, tau);
                double mark = Double.isFinite(onCurve) ? onCurve : mid;
                if (!Double.isFinite(mark) || !Double.isFinite(mid)) {
                    marked = false;
                    continue;
                }
                double size = lot.side * lot.qty * spec.optionMultiplier();
                unrealized += (mark - lot.entryPx) * size;
                unrealizedMid += (mid - lot.entryPx) * size;
            }
        }
        if (hedger.netpos != 0) {
            if (Double.isFinite(forward)) {
                double futuresPnl = (forward - hedger.avgPx) * hedger.netpos * spec.futuresMultiplier();
                unrealized += futuresPnl;
                unrealizedMid += futuresPnl;
            } else {
                marked = false;
            }
        }
        return new VolRevEngine.Totals(realized, unrealized, unrealizedMid, fees, marked, offCurve);
    }

    /** The option at the instant curve's vol, or NaN without a curve, a futures mid, or a point at its strike. */
    private static double curveMark(InstantCurveFrame curve, VolRevEngine.OptionTerm term, double forward) {
        if (curve == null || !(forward > 0)) return Double.NaN;
        double lnk = Math.log(term.strike() / forward);
        if (!CenterBand.inRange(lnk)) return Double.NaN;
        double iv = CenterBand.centerAt(curve.iv(), lnk);
        return iv > 0 ? OptionPricing.price(forward, term.strike(), curve.tau(), curve.rate(), iv, term.call())
            : Double.NaN;
    }

    /**
     * The held contracts on {@code request}'s curve minus on the current instant C curve. With every
     * parameter zero the result is exactly zero. A strike outside the curve takes its end value.
     */
    StressTest.Result stress(StressTest.Request request, long nowMs) {
        InstantCurveFrame curve = curve(nowMs);
        if (curve == null) return StressTest.Result.failed(request, nowMs, "no instant C curve: the centre service "
            + "has published none in the last " + VolRevEngine.INSTANT_MAX_AGE_MS / 1000 + " s, or its last fit failed");
        VolRevEngine.Quote futures = hedger.quote;
        if (futures == null || !futures.twoSided()) {
            return StressTest.Result.failed(request, nowMs, "no two-sided futures quote of " + spec.underlying());
        }
        double before = futures.mid();
        double after = before * (1 + request.forwardPct() / 100);
        List<StressTest.Row> rows = new ArrayList<>();
        double total = 0;
        List<OptionQuotingStrategy> held = new ArrayList<>(holders);
        held.sort(Comparator.<OptionQuotingStrategy>comparingDouble(leg -> leg.term.strike())
            .thenComparing(leg -> !leg.term.call()));
        for (OptionQuotingStrategy leg : held) {
            double strike = leg.term.strike();
            double lnkNow = Math.log(strike / before);
            double lnkAfter = Math.log(strike / after);
            double lnkBase = request.stickyStrike() ? lnkNow : lnkAfter;
            double ivNow = CenterBand.centerAt(curve.iv(), lnkNow);
            double x = lnkAfter / StressTest.SLOPE_UNIT;
            double shifted = CenterBand.centerAt(curve.iv(), lnkBase)
                + (request.atm() + request.skew() * x + request.curvature() * x * x) / 100;
            double ivStress = Math.max(StressTest.MIN_IV, shifted);
            boolean clamped = !CenterBand.inRange(lnkNow) || !CenterBand.inRange(lnkBase) || ivStress != shifted;
            double priceNow = OptionPricing.price(before, strike, curve.tau(), curve.rate(), ivNow, leg.term.call());
            double priceStress = OptionPricing.price(after, strike, curve.tau(), curve.rate(), ivStress,
                leg.term.call());
            double change = (priceStress - priceNow) * leg.netpos() * spec.optionMultiplier();
            total += change;
            rows.add(new StressTest.Row(leg.code(), leg.term.call(), strike, leg.netpos(), ivNow, ivStress, priceNow,
                priceStress, change, clamped));
        }
        if (hedger.netpos != 0) {
            double change = (after - before) * hedger.netpos * spec.futuresMultiplier();
            total += change;
            rows.add(new StressTest.Row(spec.underlying(), null, null, hedger.netpos, null, null, before, after,
                change, false));
        }
        return new StressTest.Result(request.requestId(), spec.underlying(), nowMs, curve.fittedAt(), before, after,
            total, rows, "");
    }

    /** Mid; without a two-sided quote the centre's Black-76 price; without a centre the intrinsic value. */
    private double optionMark(OptionQuotingStrategy leg, OptionQuotingStrategy.Lot lot, double forward, double tau) {
        VolRevEngine.Quote quote = leg.quote;
        if (quote != null && quote.twoSided()) return quote.mid();
        if (!Double.isFinite(forward)) return Double.NaN;
        if (view != null && view.center() != null && tau > 0) {
            double lnk = Math.log(lot.strike / forward);
            if (CenterBand.inRange(lnk)) {
                double iv = view.centerAt(lnk, lot.strike);
                if (Double.isFinite(iv) && iv > 0) return OptionPricing.price(forward, lot.strike, tau, 0, iv, lot.call);
            }
        }
        return lot.call ? Math.max(forward - lot.strike, 0) : Math.max(lot.strike - forward, 0);
    }

    // ------------------------------------------------------------------ state

    VolRevEngine.ChainState snapshot() {
        List<VolRevEngine.LotState> lots = new ArrayList<>();
        List<String> buy = new ArrayList<>();
        List<String> sell = new ArrayList<>();
        for (OptionQuotingStrategy leg : holders) {
            for (OptionQuotingStrategy.Lot lot : leg.lots) {
                lots.add(new VolRevEngine.LotState(lot.id, lot.code, lot.call, lot.strike, lot.side, lot.qty,
                    lot.entryPx, VolRevEngine.text(lot.entryDay), lot.entryIv, lot.nextCheckMs));
            }
        }
        for (OptionQuotingStrategy leg : legs.values()) {
            if (leg.disarmedBuy) buy.add(leg.code());
            if (leg.disarmedSell) sell.add(leg.code());
        }
        return new VolRevEngine.ChainState(spec.underlying(), VolRevEngine.text(periodStart), realized, fees,
            hedger.netpos, hedger.avgPx, VolRevEngine.text(tradingDay), expired, lots, buy, sell);
    }

    void restore(VolRevEngine.ChainState saved) {
        periodStart = VolRevEngine.date(saved.periodStart());
        realized = saved.realized();
        fees = saved.fees();
        hedger.netpos = saved.futNet();
        hedger.avgPx = saved.futAvg();
        tradingDay = VolRevEngine.date(saved.tradingDay());
        expired = saved.expired();
        for (VolRevEngine.LotState lot : saved.lots()) {
            OptionQuotingStrategy leg = engine.register(this, new VolRevEngine.OptionTerm(lot.code(), lot.call(), lot.strike()));
            leg.addLot(new OptionQuotingStrategy.Lot(lot.id(), lot.code(), lot.call(), lot.strike(), lot.side(),
                lot.qty(), lot.entryPx(), VolRevEngine.date(lot.entryDay()), lot.entryIv(), lot.nextCheckMs()));
        }
        for (String code : saved.disarmedBuy()) {
            OptionQuotingStrategy leg = known(code);
            if (leg != null) leg.disarmedBuy = true;
        }
        for (String code : saved.disarmedSell()) {
            OptionQuotingStrategy leg = known(code);
            if (leg != null) leg.disarmedSell = true;
        }
    }

    /** A disarmed gate of a contract not seen yet: create its sub-strategy so the gate survives the restart. */
    private OptionQuotingStrategy known(String code) {
        VolRevEngine.OptionTerm term = VolRevEngine.optionTerm(code, spec.underlying());
        return term == null ? null : engine.register(this, term);
    }

    void positions(Map<String, Integer> out) {
        for (OptionQuotingStrategy leg : holders) {
            for (OptionQuotingStrategy.Lot lot : leg.lots) out.merge(lot.code, lot.side * lot.qty, Integer::sum);
        }
        if (hedger.netpos != 0) out.merge(spec.underlying(), hedger.netpos, Integer::sum);
    }

    void averagePrices(Map<String, double[]> sums) {
        for (OptionQuotingStrategy leg : holders) {
            for (OptionQuotingStrategy.Lot lot : leg.lots) {
                double[] sum = sums.computeIfAbsent(lot.code, key -> new double[2]);
                sum[0] += lot.entryPx * lot.qty;
                sum[1] += lot.qty;
            }
        }
        if (hedger.netpos != 0) sums.put(spec.underlying(), new double[] {hedger.avgPx, 1});
    }

    /** Lots held across this chain's sub-strategies. */
    int heldLots() {
        int total = 0;
        for (OptionQuotingStrategy leg : holders) total += leg.lotQty();
        return total;
    }
}
