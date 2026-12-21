package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.panel.center.CenterBand;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The sub-strategy of one option contract, as C++ {@code OptionQuotingStrategy}:
 * it owns the contract's book, its signal gates, its lots and its orders. What
 * the contracts share (the centre, the pool, the portfolio delta, the period
 * ledger) lives in its {@link OptionManager}.
 */
final class OptionQuotingStrategy {

    /** One entry's position: research books every entry as its own lot with its own exit clock. */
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

    final OptionManager manager;
    final VolRevEngine.OptionTerm term;
    /** Today's book; null until the contract quotes in the current session. */
    VolRevEngine.Quote quote;
    /** Research {@code _first_crossing} gates: true once a side fired, until it re-arms. */
    /** How long a contract waits to retry an entry the gateway refused. */
    static final long REFUSED_RETRY_MS = 60_000;

    boolean disarmedBuy;
    boolean disarmedSell;
    /** After the gateway refused an entry, no new one before this: signals are sampled every second. */
    long refusedUntilMs = Long.MIN_VALUE;
    /** The frame's robust half spread of this contract, NaN before one. */
    double robustHs = Double.NaN;
    /** +1 buy / -1 sell: an entry whose FAK came back short, retried on the next tick; 0 none. */
    int retrySide;
    long pendingEntry;
    final List<Lot> lots = new ArrayList<>();
    /** IV of the latest mid while a lot is held, NaN otherwise: the delta is taken at it. */
    double markIv = Double.NaN;
    /** The trader's control of this contract (docs/architecture/33 §3). */
    LegControl control = LegControl.DEFAULT;
    /** The latest frame's excess over the entry band on each side, NaN before one: reported, not traded on. */
    double lastExcessBuy = Double.NaN;
    double lastExcessSell = Double.NaN;

    OptionQuotingStrategy(OptionManager manager, VolRevEngine.OptionTerm term) {
        this.manager = manager;
        this.term = term;
    }

    String code() {
        return term.id();
    }

    /** The sub-strategy's own net position, signed: what open/close is decided against. */
    int netpos() {
        int qty = 0;
        for (Lot lot : lots) qty += lot.side * lot.qty;
        return qty;
    }

    int lotQty() {
        int qty = 0;
        for (Lot lot : lots) qty += lot.qty;
        return qty;
    }

    /** A new trading day: the previous session's book, gates and retries are gone. */
    void newDay() {
        disarmedBuy = false;
        disarmedSell = false;
        retrySide = 0;
        robustHs = Double.NaN;
        quote = null;
        // carried lots are checked from the day's first futures quote on, as the research does
        for (Lot lot : lots) {
            lot.nextCheckMs = Long.MAX_VALUE;
            lot.awaitQuote = false;
        }
    }

    // ------------------------------------------------------------------ market data

    /**
     * A new quote of this contract.
     *
     * @return false inside the opening delay: the quote only updated the book and the mark
     */
    boolean onQuote(VolRevEngine.Quote next, long nowMs) {
        quote = next;
        boolean held = !lots.isEmpty();
        if (held) refreshMarkIv(nowMs);
        if (!manager.live(nowMs)) return false;
        if (control.mode() == LegControl.Mode.FLATTEN) {
            retrySide = 0;
            flatten();
            return true;
        }
        if (held && control.exits()) {
            for (Lot lot : List.copyOf(lots)) {
                if (lot.pendingOrder != 0) continue;
                if (lot.retryExit) {
                    lot.retryExit = false;
                    if (exitDue(lot, nowMs)) sendExit(lot);
                } else if (lot.awaitQuote && !manager.tooWide(next)) {
                    lot.awaitQuote = false;
                    lot.nextCheckMs = nowMs + manager.config().checkEveryMs();
                    if (exitDue(lot, nowMs)) sendExit(lot);
                }
            }
        }
        if (retrySide != 0) {
            int side = retrySide;
            retrySide = 0;
            retryEntry(side, nowMs);
        }
        return true;
    }

    private void refreshMarkIv(long nowMs) {
        double forward = manager.forward(nowMs);
        double tau = manager.tau();
        if (quote == null || !quote.twoSided() || !(forward > 0) || !(tau > 0)) return;
        double iv = ResearchIv.solve(quote.mid(), forward, term.strike(), tau, term.call());
        if (Double.isFinite(iv) && iv > 0) markIv = iv;
    }

    // ------------------------------------------------------------------ entries

    /** The frame's verdict on this contract: excess over the band on each side, through the gates. */
    void signal(double lnk, double ivBid, double ivAsk, double tau, long nowMs, boolean opens) {
        double cen = manager.centre(lnk, term.strike());
        double theta = manager.theta(tau, lnk, term.strike(), robustHs) * control.thetaMult();
        if (!Double.isFinite(cen) || !Double.isFinite(theta)) return;
        double excBuy = (cen - ivAsk) - theta;
        double excSell = (ivBid - cen) - theta;
        lastExcessBuy = excBuy;
        lastExcessSell = excSell;
        if (crossBuy(excBuy, theta)) entry(+1, nowMs, opens, ivAsk);
        if (crossSell(excSell, theta)) entry(-1, nowMs, opens, ivBid);
    }

    /**
     * Research {@code _first_crossing}: fires the first time excess exceeds
     * min_excess, then stays quiet until the raw excess falls to -rearm x theta.
     */
    private boolean crossBuy(double excess, double theta) {
        if (!disarmedBuy) {
            if (excess > manager.config().minExcess()) {
                disarmedBuy = true;
                return true;
            }
            return false;
        }
        if (excess <= -theta * manager.config().rearmFrac()) disarmedBuy = false;
        return false;
    }

    private boolean crossSell(double excess, double theta) {
        if (!disarmedSell) {
            if (excess > manager.config().minExcess()) {
                disarmedSell = true;
                return true;
            }
            return false;
        }
        if (excess <= -theta * manager.config().rearmFrac()) disarmedSell = false;
        return false;
    }

    private void entry(int side, long nowMs, boolean opens, double iv) {
        if (!opens || !control.opens()) return;
        if (nowMs < refusedUntilMs) {
            // still waiting out a refusal: the crossing stays unused for the retry
            rearm(side);
            return;
        }
        if (quote == null || !manager.inPool(term.strike())) return;
        if (nowMs - quote.atMs() > manager.config().maxQuoteAgeMs()) return;
        int qty = manager.engine().entryQty(this);
        if (qty <= 0) return;
        double price = side > 0 ? quote.ask() : quote.bid();
        long id = manager.engine().send(manager, this, VolRevEngine.Kind.ENTRY, code(), side, qty,
            VolRevEngine.offset(netpos(), side), price, null, iv);
        if (id > 0) {
            pendingEntry = id;
            return;
        }
        // the order never left (local risk refused it, already alerted): the crossing is not used
        // up, so the signal is tried again once the refusal may be cleared, a minute on
        refusedUntilMs = nowMs + REFUSED_RETRY_MS;
        rearm(side);
    }

    private void rearm(int side) {
        if (side > 0) disarmedBuy = false;
        else disarmedSell = false;
    }

    /** An entry whose FAK came back short: try again on this tick if the signal still holds. */
    private void retryEntry(int side, long nowMs) {
        if (!manager.opensAllowed() || !manager.viewUsable()
            || !manager.centreFresh(nowMs, manager.config().centreStaleOpenMs())) return;
        double forward = manager.forward(nowMs);
        double tau = manager.tau();
        if (quote == null || !quote.twoSided() || !(forward > 0) || !(tau > 0)) return;
        double mid = quote.mid();
        if ((quote.ask() - quote.bid()) / mid > manager.config().maxSpreadRel()) return;
        double ivBid = ResearchIv.solve(quote.bid(), forward, term.strike(), tau, term.call());
        double ivAsk = ResearchIv.solve(quote.ask(), forward, term.strike(), tau, term.call());
        if (!manager.ivOk(ivBid) || !manager.ivOk(ivAsk)) return;
        double lnk = Math.log(term.strike() / forward);
        if (!CenterBand.inRange(lnk)) return;
        double hs = Double.isFinite(robustHs) ? robustHs : 0.5 * (ivAsk - ivBid);
        double cen = manager.centre(lnk, term.strike());
        double theta = manager.theta(tau, lnk, term.strike(), hs) * control.thetaMult();
        double excess = side > 0 ? (cen - ivAsk) - theta : (ivBid - cen) - theta;
        if (excess > manager.config().minExcess()) entry(side, nowMs, true, side > 0 ? ivAsk : ivBid);
    }

    void applyEntry(VolRevEngine.Pending order, double price, int fill) {
        manager.startPeriod();
        LocalDate day = manager.tradingDay();
        for (Lot lot : lots) {
            if (lot.side == order.side && lot.entryDay != null && lot.entryDay.equals(day)) {
                lot.entryPx = (lot.entryPx * lot.qty + price * fill) / (lot.qty + fill);
                lot.qty += fill;
                return;
            }
        }
        VolRevEngine engine = manager.engine();
        Lot lot = new Lot(engine.nextLotId(), code(), term.call(), term.strike(), order.side, fill, price, day,
            Double.isFinite(order.entryIv) ? order.entryIv : 0.3, engine.now() + manager.config().checkEveryMs());
        addLot(lot);
        if (Double.isFinite(order.entryIv) && Double.isNaN(markIv)) markIv = order.entryIv;
    }

    void addLot(Lot lot) {
        if (lots.isEmpty()) manager.holding(this);
        lots.add(lot);
    }

    // ------------------------------------------------------------------ exits

    /** The timer reached a lot's check: wait for an acceptable book, or exit if it reverted. */
    void check(Lot lot, long nowMs) {
        // keep the lot's own 30 s grid (research schedules check events at fixed offsets)
        long every = Math.max(1, manager.config().checkEveryMs());
        lot.nextCheckMs += ((nowMs - lot.nextCheckMs) / every + 1) * every;
        if (control.mode() == LegControl.Mode.FLATTEN) {
            flatten();
            return;
        }
        if (!control.exits()) return;
        if (quote != null && manager.inPool(lot.strike) && manager.tooWide(quote)) {
            lot.awaitQuote = true;
        } else if (exitDue(lot, nowMs)) {
            sendExit(lot);
        }
    }

    /** Research's 30 s check: the tradable side's IV is back at the centre. */
    private boolean exitDue(Lot lot, long nowMs) {
        if (manager.expired() || !manager.inPool(lot.strike) || !manager.viewUsable()
            || !manager.centreFresh(nowMs, manager.config().centreStaleExitMs())) return false;
        double forward = manager.forward(nowMs);
        double tau = manager.tau();
        if (quote == null || !quote.twoSided() || !(forward > 0) || !(tau > 0)) return false;
        double mid = quote.mid();
        if (!(mid > 0) || (quote.ask() - quote.bid()) / mid > manager.config().maxSpreadRel()) return false;
        double lnk = Math.log(lot.strike / forward);
        if (!CenterBand.inRange(lnk)) return false;
        double ivMid = ResearchIv.solve(mid, forward, lot.strike, tau, lot.call);
        if (!Double.isFinite(ivMid)) return false;
        double ivBid = ResearchIv.solve(quote.bid(), forward, lot.strike, tau, lot.call);
        double ivAsk = ResearchIv.solve(quote.ask(), forward, lot.strike, tau, lot.call);
        double hs = Double.isFinite(ivBid) && Double.isFinite(ivAsk) ? 0.5 * (ivAsk - ivBid) : 0.0;
        double cen = manager.centre(lnk, lot.strike);
        double theta = manager.theta(tau, lnk, lot.strike, hs);
        if (!Double.isFinite(cen) || !Double.isFinite(theta) || theta <= 0) return false;
        double ivSide = lot.side > 0 ? ivBid : ivAsk;
        if (!Double.isFinite(ivSide)) return false;
        double dev = ivSide - cen;
        double exitFrac = manager.config().exitFrac();
        return lot.side > 0 ? dev >= -exitFrac * theta : dev <= exitFrac * theta;
    }

    private void sendExit(Lot lot) {
        if (quote == null || !quote.twoSided()) return;
        double price = lot.side > 0 ? quote.bid() : quote.ask();
        long id = manager.engine().send(manager, this, VolRevEngine.Kind.EXIT, lot.code, -lot.side, lot.qty,
            VolRevEngine.offset(netpos(), -lot.side), price, lot, Double.NaN);
        if (id > 0) lot.pendingOrder = id;
    }

    /**
     * A new control. FLATTEN closes at once when the book allows; HALT and
     * CLOSE_ONLY take effect on the next decision. Orders in flight are FAK and
     * end by themselves: nothing is cancelled.
     */
    void setControl(LegControl next, long nowMs) {
        control = next;
        if (next.mode() == LegControl.Mode.FLATTEN && nowMs != Long.MIN_VALUE && manager.live(nowMs)) flatten();
    }

    /** FLATTEN: every lot not already closing goes at the opposite price, on an acceptable book. */
    private void flatten() {
        if (lots.isEmpty() || quote == null || manager.tooWide(quote) || manager.expired()) return;
        for (Lot lot : List.copyOf(lots)) {
            if (lot.pendingOrder == 0) sendExit(lot);
        }
    }

    /**
     * Why this contract would not open now, as a code the desk labels; empty when nothing
     * holds it back (it opens once the excess crosses the band).
     */
    String block(long nowMs) {
        switch (control.mode()) {
            case HALT -> {
                return "HALTED";
            }
            case FLATTEN -> {
                return lots.isEmpty() ? "FLATTENED" : "FLATTENING";
            }
            case CLOSE_ONLY -> {
                return "CLOSE_ONLY";
            }
            default -> {
            }
        }
        if (!manager.live(nowMs)) return "NOT_LIVE";
        if (!manager.opensAllowed()) return "OPENS_BLOCKED";
        if (!manager.viewUsable()) return "NO_CENTRE";
        if (!manager.centreFresh(nowMs, manager.config().centreStaleOpenMs())) return "CENTRE_STALE";
        if (!manager.inPool(term.strike())) return "OUT_OF_POOL";
        if (manager.engine().entryRoom(this) <= 0) return "LOTS_FULL";
        return "";
    }

    void applyExit(VolRevEngine.Pending order, double price, int fill) {
        Lot lot = order.lot;
        manager.book(lot.side * (price - lot.entryPx) * fill * manager.spec().optionMultiplier());
        lot.qty -= fill;
        if (lot.qty <= 0) {
            lots.remove(lot);
            if (lots.isEmpty()) {
                markIv = Double.NaN;
                manager.flat(this);
            }
        }
    }

    /** Lots of this contract settled at expiry: they leave the book. */
    void clearLots() {
        lots.clear();
        markIv = Double.NaN;
    }

    /** Delta of the lots in futures lots, at the mark IV (the entry IV before a mark exists). */
    double delta(double forward, double tau, double ratio, double sum) {
        for (Lot lot : lots) {
            double iv = Double.isNaN(markIv) ? lot.entryIv : markIv;
            double d = tau > 0 && iv > 0
                ? OptionPricing.greeks(forward, lot.strike, tau, 0, iv, lot.call).delta()
                : (lot.call ? (forward > lot.strike ? 1 : 0) : (forward < lot.strike ? -1 : 0));
            sum += lot.side * lot.qty * d * ratio;
        }
        return sum;
    }
}
