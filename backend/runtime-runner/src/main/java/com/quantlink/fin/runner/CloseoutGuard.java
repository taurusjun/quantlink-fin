package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

/**
 * P0-06b: closeout belongs to the trading host, not to a management-plane timer.
 *
 * <p>The runner checks its own clock against the instrument session windows and
 * flattens its own ledger. A control-plane or database outage can no longer
 * leave an overnight naked position. The control-plane scheduler stays as a
 * backstop for strategies whose runner is down.</p>
 */
public final class CloseoutGuard {
    private static final Logger log = LoggerFactory.getLogger(CloseoutGuard.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** Best bid/ask for an instrument, or null when no scoped quote exists. */
    public record Quote(double bid, double ask) {
    }

    private final String strategyId;
    private final Set<String> fired = new HashSet<>();

    public CloseoutGuard(String strategyId) {
        this.strategyId = strategyId;
    }

    /**
     * @param minutesBefore how long before session end to flatten
     * @param tickLookup    scoped tick for an instrument, or null when absent
     */
    public void check(long nowMillis, Portfolio portfolio, OrderGateway gateway,
                      int minutesBefore, Function<String, Quote> quoteLookup) {
        if (minutesBefore <= 0) return;
        LocalDate today = LocalDate.now(ZONE);
        for (Portfolio.Position position : portfolio.snapshot().values()) {
            int net = position.netQty();
            if (net == 0) continue;
            String instrument = position.instrumentId();
            if (!gateway.nearSessionEnd(instrument, minutesBefore, nowMillis)) continue;
            String key = instrument + ":" + today;
            if (fired.contains(key)) continue;
            Quote quote = quoteLookup.apply(instrument);
            if (quote == null) {
                // No scoped quote: never invent a price for a closeout. The
                // control-plane backstop still owns this case.
                log.warn("[closeout] no scoped tick, deferring instrument=" + instrument);
                continue;
            }
            Side side = net > 0 ? Side.SELL : Side.BUY;
            double raw = net > 0 ? quote.bid() : quote.ask();
            if (raw <= 0) {
                log.warn("[closeout] no book side, deferring instrument=" + instrument);
                continue;
            }
            double price = gateway.alignPrice(instrument, side, raw);
            try {
                gateway.submit(new OrderIntent(strategyId, instrument, side, price,
                    Math.abs(net), false, TimeInForce.FAK, "CLOSE"));
                fired.add(key);
                log.warn("[closeout] local flatten strategy=" + strategyId
                    + " instrument=" + instrument + " qty=" + Math.abs(net)
                    + " side=" + side + " price=" + price);
            } catch (Exception ex) {
                // Keep it un-fired so the next loop retries.
                log.error("[closeout] local flatten failed strategy=" + strategyId
                    + " instrument=" + instrument + ": " + ex.getMessage());
            }
        }
    }
}
