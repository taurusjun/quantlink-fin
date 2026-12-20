package com.quantlink.fin.runner.volrev;

/**
 * The futures sub-strategy of a chain, as C++ {@code HedgingStrategy}: it
 * holds the futures position and trades it against the portfolio delta its
 * {@link OptionManager} sums over the option sub-strategies.
 */
final class HedgingStrategy {
    final OptionManager manager;
    /** Today's futures book; null until the futures quote in the current session. */
    VolRevEngine.Quote quote;
    int netpos;
    double avgPx;
    long pendingOrder;

    HedgingStrategy(OptionManager manager) {
        this.manager = manager;
    }

    String code() {
        return manager.spec().underlying();
    }

    /**
     * Research {@code hedge_order_qty(mode="round")}: past the threshold, trade the
     * futures to the nearest whole lot. One order at a time; a short FAK is
     * picked up again by the next tick.
     */
    void hedge(long nowMs) {
        if (manager.expired() || pendingOrder != 0) return;
        double forward = manager.forward(nowMs);
        if (!(forward > 0)) return;
        double total = manager.portfolioDelta(forward);
        if (Math.abs(total) <= manager.config().hedgeThreshold()) return;
        int qty = (int) Math.floor(Math.abs(total) + 0.5);
        if (qty < 1) return;
        int side = total > 0 ? -1 : +1;
        String offset = VolRevEngine.offset(netpos, side);
        // a close never exceeds the position: the rest opens on the next tick
        if ("CLOSE".equals(offset)) qty = Math.min(qty, Math.abs(netpos));
        double price = side > 0 ? quote.ask() : quote.bid();
        long id = manager.engine().send(manager, null, VolRevEngine.Kind.HEDGE, code(), side, qty, offset,
            price, null, Double.NaN);
        if (id > 0) pendingOrder = id;
    }

    void applyFill(int side, double price, int fill) {
        manager.startPeriod();
        int signed = side * fill;
        int before = netpos;
        if (before == 0 || Integer.signum(before) == Integer.signum(signed)) {
            avgPx = (avgPx * Math.abs(before) + price * fill) / (Math.abs(before) + fill);
            netpos = before + signed;
        } else {
            int closing = Math.min(fill, Math.abs(before));
            manager.book(Integer.signum(before) * (price - avgPx) * closing * manager.spec().futuresMultiplier());
            netpos = before + signed;
            int opening = fill - closing;
            if (opening > 0) avgPx = price;
            if (netpos == 0) avgPx = 0;
        }
    }
}
