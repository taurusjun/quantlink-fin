package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
 * <p>Laid out as the C++ option strategies: one {@link OptionQuotingStrategy} per
 * option contract, one {@link HedgingStrategy} per chain's futures, and per chain
 * an {@link OptionManager} holding what they share (centre, pool, portfolio delta,
 * period ledger). This class plays the C++ process: it routes each event to its
 * sub-strategy, sends their orders, books the fills, and keeps the limits and the
 * loss alert that span every chain.</p>
 *
 * <p>docs/architecture/32-波动率曲面回归策略.md maps every rule to the research.</p>
 */
final class VolRevEngine {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** A futures mid older than this is no forward: no frame, exit check or hedge on it. */
    static final long FORWARD_MAX_AGE_MS = 60_000;
    /** The centre service repeats its curve every few seconds; older than this, options are marked at mid. */
    static final long INSTANT_MAX_AGE_MS = 60_000;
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

    /**
     * One period's PnL, or the group's.
     *
     * @param unrealized    options at the instant C curve's vol, the PnL shown and alerted on
     * @param unrealizedMid the same position at quote mids, for comparison
     * @param offCurve      option contracts {@code unrealized} holds at mid because the curve had no value
     */
    record Totals(double realized, double unrealized, double unrealizedMid, double fees, boolean marked,
                  int offCurve) {
        double pnl() {
            return realized - fees + unrealized;
        }

        double pnlMid() {
            return realized - fees + unrealizedMid;
        }

        Totals plus(Totals other) {
            return new Totals(realized + other.realized, unrealized + other.unrealized,
                unrealizedMid + other.unrealizedMid, fees + other.fees, marked && other.marked,
                offCurve + other.offCurve);
        }
    }

    enum Kind { ENTRY, EXIT, HEDGE }

    /** An order in flight, and the sub-strategy that sent it. */
    static final class Pending {
        final long id;
        final Kind kind;
        final OptionManager manager;
        /** The option sub-strategy; null for a hedge. */
        final OptionQuotingStrategy leg;
        final String code;
        final int side;
        final int qty;
        final String offset;
        final OptionQuotingStrategy.Lot lot;
        final double entryIv;
        int filled;
        int reportedFilled;
        int terminalFilled = -1;
        final Set<String> trades = new HashSet<>();

        Pending(long id, Kind kind, OptionManager manager, OptionQuotingStrategy leg, String code, int side,
                int qty, String offset, OptionQuotingStrategy.Lot lot, double entryIv) {
            this.id = id;
            this.kind = kind;
            this.manager = manager;
            this.leg = leg;
            this.code = code;
            this.side = side;
            this.qty = qty;
            this.offset = offset;
            this.lot = lot;
            this.entryIv = entryIv;
        }
    }

    private final TradingDayClock clock;
    private final Orders orders;
    private final Alerts alerts;
    private final String strategyId;
    private VolRevConfig config;
    private final Map<String, OptionManager> managers = new LinkedHashMap<>();
    /** Instrument -> its chain's manager: the futures and every option seen so far. */
    private final Map<String, OptionManager> byInstrument = new HashMap<>();
    private final Set<String> unknown = new HashSet<>();
    private final Map<Long, Pending> pending = new HashMap<>();
    // Single writer. One entry per leg; all three limits read the same outstanding remainder.
    private final Map<OptionQuotingStrategy, Integer> reserved = new HashMap<>();
    private long nextLotId = 1;
    /** The controls in force (docs/architecture/33 §3) and the contracts the last revision could not take. */
    private LegControl.Controls controls = LegControl.Controls.NONE;
    private List<Rejection> rejected = List.of();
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
        for (ChainSpec spec : specs) {
            OptionManager manager = new OptionManager(this, spec, VolRevConfig.Mode.ACTIVE);
            managers.put(spec.underlying(), manager);
            byInstrument.put(spec.underlying(), manager);
        }
        setConfig(config);
    }

    /** The manager of an instrument: its futures, or an option whose id names the futures and a strike. */
    OptionManager managerOf(String instrumentId) {
        OptionManager known = byInstrument.get(instrumentId);
        if (known != null || unknown.contains(instrumentId)) return known;
        for (OptionManager manager : managers.values()) {
            OptionTerm term = optionTerm(instrumentId, manager.spec().underlying());
            if (term != null) {
                register(manager, term);
                return manager;
            }
        }
        unknown.add(instrumentId);
        return null;
    }

    /** Creates the sub-strategy of an option and routes its events to its manager. */
    OptionQuotingStrategy register(OptionManager manager, OptionTerm term) {
        byInstrument.put(term.id(), manager);
        return manager.leg(term);
    }

    /** Whether the strategy trades this instrument; the runner filters the feed with it. */
    boolean tracks(String instrumentId) {
        return managerOf(instrumentId) != null;
    }

    // ------------------------------------------------------------------ inputs

    /** New trading parameters; the chain list itself needs a restart (the runner checks). */
    void setConfig(VolRevConfig next) {
        this.config = next;
        for (VolRevConfig.Chain chain : next.chains()) {
            OptionManager known = managers.get(chain.underlying());
            if (known != null) {
                known.mode = chain.mode();
                known.maxLots = chain.maxLots();
            }
        }
    }

    /**
     * A new revision of the per-contract controls. A contract that is not an option of a
     * configured chain is rejected and reported; the rest of the revision applies.
     */
    void onLegControls(LegControl.Controls next) {
        if (next == null || next.revision() == controls.revision()) return;
        Map<String, LegControl> accepted = new LinkedHashMap<>();
        List<Rejection> rejections = new ArrayList<>();
        for (Map.Entry<String, LegControl> entry : next.byInstrument().entrySet()) {
            String id = entry.getKey();
            OptionManager manager = managerOf(id);
            if (manager == null || id.equals(manager.spec().underlying())) {
                rejections.add(new Rejection(next.revision(), id, "not an option of a configured chain"));
                continue;
            }
            accepted.put(id, entry.getValue());
        }
        controls = new LegControl.Controls(next.revision(), accepted);
        rejected = List.copyOf(rejections);
        for (OptionManager manager : managers.values()) manager.applyControls(controls, nowMs);
        for (Rejection rejection : rejections) {
            alerts.alert("VOLREV_CONTROL_REJECTED", rejection.instrumentId(), "control revision "
                + rejection.revision() + ": " + rejection.reason());
        }
    }

    /** Blocks new entries (a startup reconciliation found the venue disagreeing with the state file). */
    void blockOpens(boolean blocked) {
        this.openBlocked = blocked;
    }

    /** The centre frame a chain is priced with: its adjustment revision, sequence and time (33 §5.2). */
    record CentreUse(String underlying, long adjustRevision, long frameSeq, long frameTimeMs) {
    }

    /**
     * A frame of the centre service (docs/architecture/33 §4): it proves the service alive,
     * and its view, when it has one, is the centre from now on; {@code use} says which frame
     * that is, for the strategy's report.
     */
    void onCentreFrame(String underlying, SurfaceCenter.View view, CentreUse use, long nowMs) {
        OptionManager manager = managers.get(underlying);
        if (manager == null) return;
        manager.onCentreSeen(nowMs);
        if (view != null) manager.onCenter(view, use);
    }

    /** The centre service's instant C curve of a chain: options are marked with it from now on (33 §4.5). */
    void onInstantCurve(InstantCurveFrame frame, long nowMs) {
        OptionManager manager = managers.get(frame.chainId());
        if (manager != null) manager.onInstantCurve(frame, nowMs);
    }

    /** What the chain's position would gain on a shifted curve; reads the position, changes nothing. */
    StressTest.Result stress(StressTest.Request request, long nowMs) {
        OptionManager manager = managers.get(request.chainId());
        return manager == null
            ? StressTest.Result.failed(request, nowMs, request.chainId() + " is not a chain of this strategy")
            : manager.stress(request, nowMs);
    }

    /** The futures' previous settlement price of {@code day}: the anchor of that day's fixed pool. */
    void onPoolAnchor(String underlying, LocalDate day, double s0) {
        OptionManager manager = managers.get(underlying);
        if (manager != null && day != null && s0 > 0) manager.onPoolAnchor(day, s0);
    }

    void onQuote(String instrumentId, double bid, double ask, long nowMs) {
        OptionManager manager = managerOf(instrumentId);
        if (manager == null) return;
        this.nowMs = Math.max(this.nowMs, nowMs);
        manager.roll(nowMs);
        manager.onQuote(instrumentId, new Quote(bid, ask, nowMs), nowMs);
    }

    /** Sampling frames, exit checks and the day boundary; called at least every {@code sampleMs}. */
    void onTimer(long nowMs) {
        this.nowMs = Math.max(this.nowMs, nowMs);
        for (OptionManager manager : managers.values()) manager.onTimer(nowMs);
        checkLoss(nowMs);
    }

    double fillIv(String instrument, double price, long atMs) {
        OptionManager owner = byInstrument.get(instrument);
        return owner == null ? Double.NaN : owner.fillIv(instrument, price, atMs);
    }

    void onTrade(long clientOrderId, String tradeId, String instrumentId, Side side, double price, int qty, double fee) {
        Pending order = pending.get(clientOrderId);
        if (order == null) {
            alerts.alert("VOLREV_UNKNOWN_FILL", instrumentId, "fill of an order this strategy does not track: id="
                + clientOrderId + " " + side + " " + qty + "@" + price);
            return;
        }
        OptionManager manager = order.manager;
        if (order.trades.contains(tradeId)) return;
        if (!order.code.equals(instrumentId) || side != (order.side > 0 ? Side.BUY : Side.SELL)
            || qty <= 0 || qty > order.qty - order.filled) {
            alerts.alert("VOLREV_INVALID_FILL", instrumentId, "invalid fill for order " + clientOrderId);
            return;
        }
        order.trades.add(tradeId);
        int fill = qty;
        order.filled += fill;
        manager.addFee(fee);
        switch (order.kind) {
            case ENTRY -> {
                order.leg.applyEntry(order, price, fill);
                reserved.put(order.leg, order.qty - order.filled);
            }
            case EXIT -> order.leg.applyExit(order, price, fill);
            case HEDGE -> manager.hedger.applyFill(order.side, price, fill);
        }
        finishIfDone(order);
        if (manager.live(nowMs)) manager.hedger.hedge(nowMs);
    }

    void onOrderStatus(long clientOrderId, String status, int filledQty, String reason) {
        // A rejected cancellation leaves the original order live.
        if (reason != null && reason.startsWith("CANCEL_FAILED:")) return;
        Pending order = pending.get(clientOrderId);
        if (order == null || order.terminalFilled >= 0) return;
        // A late NEW or a stale cancellation must not erase previously reported fills.
        if (filledQty < Math.max(order.filled, order.reportedFilled) || filledQty > order.qty) return;
        order.reportedFilled = filledQty;
        if (!terminal(status) || ("FILLED".equals(status) && filledQty != order.qty)) return;
        order.terminalFilled = filledQty;
        finishIfDone(order);
    }

    // ------------------------------------------------------------------ outputs

    /** Every chain's period PnL, keyed by underlying. */
    Map<String, Totals> periodTotals(long nowMs) {
        Map<String, Totals> out = new LinkedHashMap<>();
        for (OptionManager manager : managers.values()) out.put(manager.spec().underlying(), manager.totals(nowMs));
        return out;
    }

    /** The strategy group's PnL: every period that has not ended. */
    Totals groupTotals(long nowMs) {
        Totals sum = new Totals(0, 0, 0, 0, true, 0);
        for (OptionManager manager : managers.values()) {
            if (manager.periodEnded()) continue;
            sum = sum.plus(manager.totals(nowMs));
        }
        return sum;
    }

    /** Net position per instrument as the strategy books it. */
    Map<String, Integer> positions() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (OptionManager manager : managers.values()) manager.positions(out);
        out.values().removeIf(value -> value == 0);
        return out;
    }

    /** Average entry price per instrument, for the position stream. */
    Map<String, Double> averagePrices() {
        Map<String, double[]> sums = new HashMap<>();
        for (OptionManager manager : managers.values()) manager.averagePrices(sums);
        Map<String, Double> out = new HashMap<>();
        sums.forEach((key, sum) -> out.put(key, sum[1] > 0 ? sum[0] / sum[1] : 0));
        return out;
    }

    boolean lossLatched() {
        return lossLatched;
    }

    /** A contract of a control revision the strategy could not take. */
    record Rejection(long revision, String instrumentId, String reason) {
    }

    /** One sub-strategy as the desk shows it; excess is over the entry band, null before a frame. */
    record LegStatus(String instrumentId, String underlying, boolean call, double strike, String mode,
                     int position, boolean pending, Double excessBuy, Double excessSell, String block) {
    }

    /**
     * The receipt the runner sends: the revision applied, what it rejected, every shown
     * sub-strategy, the centre frame each chain is priced with, and each chain's period PnL.
     */
    record ControlStatus(long appliedRevision, List<Rejection> rejected, List<LegStatus> legs,
                         List<CentreUse> centres, Map<String, Totals> pnl) {
    }

    ControlStatus controlStatus(long nowMs) {
        List<LegStatus> legs = new ArrayList<>();
        List<CentreUse> centres = new ArrayList<>();
        for (OptionManager manager : managers.values()) {
            manager.legStatuses(legs, nowMs);
            if (manager.centreUse() != null) centres.add(manager.centreUse());
        }
        return new ControlStatus(controls.revision(), rejected, legs, centres, periodTotals(nowMs));
    }

    long controlRevision() {
        return controls.revision();
    }

    LegControl.Controls controls() {
        return controls;
    }

    // ------------------------------------------------------------------ state

    record LotState(long id, String code, boolean call, double strike, int side, int qty, double entryPx,
                    String entryDay, double entryIv, long nextCheckMs) {
    }

    record ChainState(String underlying, String periodStart, double realized, double fees, int futNet,
                      double futAvg, String tradingDay, boolean expired, List<LotState> lots,
                      List<String> disarmedBuy, List<String> disarmedSell) {
    }

    /**
     * @param controlRevision the control revision in force, restored before any trading so a
     *                        control plane that cannot be reached never means "no controls"
     */
    record State(int version, long nextLotId, boolean lossLatched, List<ChainState> chains,
                 long controlRevision, Map<String, LegControl> controls) {
        static final int VERSION = 2;
    }

    State snapshot() {
        List<ChainState> out = new ArrayList<>();
        for (OptionManager manager : managers.values()) out.add(manager.snapshot());
        return new State(State.VERSION, nextLotId, lossLatched, out, controls.revision(), controls.byInstrument());
    }

    void restore(State state) {
        if (state == null) return;
        if (state.version() != State.VERSION) {
            throw new IllegalStateException("strategy state version " + state.version()
                + " is not " + State.VERSION + "; delete the state file only after flattening the account");
        }
        nextLotId = Math.max(nextLotId, state.nextLotId());
        lossLatched = state.lossLatched();
        // controls first: the sub-strategies the lots recreate take theirs as they are created
        onLegControls(new LegControl.Controls(state.controlRevision(),
            state.controls() == null ? Map.of() : state.controls()));
        for (ChainState saved : state.chains()) {
            OptionManager manager = managers.get(saved.underlying());
            if (manager == null) {
                if (!saved.lots().isEmpty() || saved.futNet() != 0) {
                    throw new IllegalStateException("state holds positions of chain " + saved.underlying()
                        + " that is not configured; keep it in volReversion.chains until it is flat");
                }
                continue;
            }
            manager.restore(saved);
        }
    }

    /**
     * Settles a chain whose expiry day has closed. Live, the next trading day's roll does it;
     * a replay that ends on the expiry day calls it after the last quote.
     */
    void settleExpired(String underlying) {
        OptionManager manager = managers.get(underlying);
        if (manager != null && manager.expiryDayDone()) manager.settleExpiry();
    }

    // ------------------------------------------------------------------ shared with the sub-strategies

    VolRevConfig config() {
        return config;
    }

    TradingDayClock clock() {
        return clock;
    }

    Alerts alerts() {
        return alerts;
    }

    boolean opensBlocked() {
        return openBlocked;
    }

    long now() {
        return nowMs;
    }

    long nextLotId() {
        return nextLotId++;
    }

    /**
     * Entry size for a sub-strategy: one entry in flight per contract, within the
     * contract, chain and strategy limits (lots held plus entries in flight).
     */
    int entryQty(OptionQuotingStrategy leg) {
        if (entryPending(leg)) return 0;
        Integer lotQty = leg.control.lotQty();
        return Math.min(lotQty != null ? lotQty : config.lotQty(), entryRoom(leg));
    }

    boolean entryPending(OptionQuotingStrategy leg) {
        return reserved.containsKey(leg);
    }

    /** Open fills transfer reserved lots to gross holdings. Exits free room only when filled. */
    int entryRoom(OptionQuotingStrategy leg) {
        long total = 0;
        long chain = leg.manager.heldLots();
        for (OptionManager manager : managers.values()) total += manager.heldLots();
        for (var entry : reserved.entrySet()) {
            total += entry.getValue();
            if (entry.getKey().manager == leg.manager) chain += entry.getValue();
        }
        Integer maxLots = leg.control.maxLots();
        int perContract = maxLots != null ? maxLots : config.maxLotsPerContract();
        long own = (long) perContract - leg.lotQty() - reserved.getOrDefault(leg, 0);
        return (int) Math.max(0, Math.min(own, Math.min(leg.manager.maxLots - chain, config.maxLotsTotal() - total)));
    }

    /**
     * Open or close, from the sub-strategy's own position, as the C++ strategies do:
     * against the position it closes, with it or from flat it opens. Which
     * close (today or yesterday) the venue needs is the ORS's business.
     */
    static String offset(int position, int side) {
        return position != 0 && Integer.signum(position) != side ? "CLOSE" : "OPEN";
    }

    /** Sends a FAK for a sub-strategy; 0 when the gateway refused it (alerted). */
    long send(OptionManager manager, OptionQuotingStrategy leg, Kind kind, String code, int side, int qty,
              String offset, double price, OptionQuotingStrategy.Lot lot, double iv) {
        Side orderSide = side > 0 ? Side.BUY : Side.SELL;
        double aligned = orders.alignPrice(code, orderSide, price);
        if (kind == Kind.ENTRY) {
            if (qty <= 0 || qty > entryQty(leg)) return 0;
            reserved.put(leg, qty);
        }
        try {
            long id = orders.submit(new OrderIntent(strategyId, code, orderSide, aligned, qty, false,
                TimeInForce.FAK, offset));
            if (id <= 0) throw new IllegalStateException("gateway returned no order id");
            if (pending.putIfAbsent(id, new Pending(id, kind, manager, leg, code, side, qty, offset, lot, iv)) != null) {
                throw new IllegalStateException("gateway reused in-flight order " + id);
            }
            return id;
        } catch (Exception ex) {
            if (kind == Kind.ENTRY) reserved.remove(leg);
            alerts.alert("VOLREV_ORDER_REJECTED", code, kind + " " + orderSide + " " + qty + "@" + aligned
                + " " + offset + " rejected: " + ex.getMessage());
            return 0;
        }
    }

    private void finishIfDone(Pending order) {
        if (order.terminalFilled != order.filled) return;
        pending.remove(order.id);
        switch (order.kind) {
            case ENTRY -> {
                OptionQuotingStrategy leg = order.leg;
                reserved.remove(leg);
                if (order.filled < order.qty) leg.retrySide = order.side;
            }
            case EXIT -> {
                OptionQuotingStrategy.Lot lot = order.lot;
                lot.pendingOrder = 0;
                if (order.leg.lots.contains(lot)) lot.retryExit = true;
            }
            case HEDGE -> {
                HedgingStrategy hedger = order.manager.hedger;
                if (hedger.pendingOrder == order.id) hedger.pendingOrder = 0;
            }
        }
    }

    private static boolean terminal(String status) {
        if (status == null) return false;
        return switch (status.toUpperCase()) {
            case "FILLED", "CANCELED", "CANCELLED", "REJECTED", "SEND_FAILED", "EXPIRED" -> true;
            default -> false;
        };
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

    static LocalDateTime local(long epochMs) {
        return Instant.ofEpochMilli(epochMs).atZone(ZONE).toLocalDateTime();
    }

    static String text(LocalDate date) {
        return date == null ? null : date.toString();
    }

    static LocalDate date(String text) {
        return text == null || text.isBlank() ? null : LocalDate.parse(text);
    }
}
