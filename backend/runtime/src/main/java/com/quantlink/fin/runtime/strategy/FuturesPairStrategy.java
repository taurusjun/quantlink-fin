package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;

/**
 * Minimal two-leg futures spread strategy. It mirrors the core shape of
 * quantlink-trading's PairwiseArbStrategy:
 *
 *   spread = mid(leg1) - priceRatio * mid(leg2)
 *   avg    = EWMA(spread)
 *   flat position: enter when spread is far enough from avg
 *   open position: exit when spread returns near avg
 *   AVG_SPREAD_AWAY: close and stop adding risk
 *
 * This is intentionally a single-order-pair implementation. A production
 * PAIR strategy still needs the full two-leg order state machine, FAK hedge,
 * daily_init and closeout rules from the C++ strategy.
 */
public final class FuturesPairStrategy implements Strategy {
    public record Config(
        String strategyId,
        String leg1,
        String leg2,
        double priceRatio,
        double tickSize,
        double dailyInitAvg,
        double alpha,
        double avgSpreadAway,
        double entrySpread,
        double exitSpread,
        int orderQty,
        int maxPairPosition,
        long cooldownMillis
    ) {
        public Config {
            if (leg1 == null || leg1.isBlank() || leg2 == null || leg2.isBlank()) {
                throw new IllegalArgumentException("leg1/leg2 are required");
            }
            if (priceRatio <= 0 || tickSize <= 0 || alpha <= 0 || alpha > 1) {
                throw new IllegalArgumentException("ratio/tick/alpha invalid");
            }
            if (avgSpreadAway <= 0 || entrySpread <= 0 || exitSpread < 0) {
                throw new IllegalArgumentException("spread thresholds invalid");
            }
            if (orderQty <= 0 || maxPairPosition <= 0) {
                throw new IllegalArgumentException("qty/max position must be positive");
            }
        }
    }

    private final Config config;
    private double avg;
    private boolean initialized;
    private long cooldownUntil;

    public FuturesPairStrategy(Config config) {
        this.config = config;
        this.avg = config.dailyInitAvg();
        this.initialized = config.dailyInitAvg() != 0;
    }

    @Override
    public String id() {
        return config.strategyId();
    }

    @Override
    public void onMarketData(StrategyContext context, MarketDataMessage message) {
        MarketDataMessage leg1 = context.marketData(config.leg1());
        MarketDataMessage leg2 = context.marketData(config.leg2());
        if (leg1 == null || leg2 == null) {
            return;
        }
        double mid1 = mid(leg1);
        double mid2 = mid(leg2);
        if (mid1 <= 0 || mid2 <= 0) {
            return;
        }
        double spread = mid1 - config.priceRatio() * mid2;
        if (!initialized) {
            avg = spread;
            initialized = true;
        } else {
            avg = (1 - config.alpha()) * avg + config.alpha() * spread;
        }

        long now = System.currentTimeMillis();
        int leg1Net = context.portfolio().position(config.leg1()).netQty();
        int leg2Net = context.portfolio().position(config.leg2()).netQty();
        int longPair = Math.min(leg1Net, -leg2Net);
        int shortPair = Math.min(-leg1Net, leg2Net);

        boolean shock = Math.abs(spread - avg) > config.tickSize() * config.avgSpreadAway();
        if (shock) {
            if (longPair > 0 || shortPair > 0) {
                closePair(context, leg1, leg2, longPair > 0, Math.max(longPair, shortPair));
                cooldownUntil = now + config.cooldownMillis();
            }
            return;
        }

        if (now < cooldownUntil) {
            return;
        }

        if (longPair > 0) {
            if (spread >= avg - config.exitSpread()) {
                closePair(context, leg1, leg2, true, longPair);
                cooldownUntil = now + config.cooldownMillis();
            }
            return;
        }
        if (shortPair > 0) {
            if (spread <= avg + config.exitSpread()) {
                closePair(context, leg1, leg2, false, shortPair);
                cooldownUntil = now + config.cooldownMillis();
            }
            return;
        }

        if (longPair + shortPair >= config.maxPairPosition()) {
            return;
        }
        if (spread < avg - config.entrySpread()) {
            openPair(context, leg1, leg2, true);
            cooldownUntil = now + config.cooldownMillis();
        } else if (spread > avg + config.entrySpread()) {
            openPair(context, leg1, leg2, false);
            cooldownUntil = now + config.cooldownMillis();
        }
    }

    private void openPair(StrategyContext context, MarketDataMessage leg1,
                          MarketDataMessage leg2, boolean longSpread) {
        Side leg1Side = longSpread ? Side.BUY : Side.SELL;
        Side leg2Side = longSpread ? Side.SELL : Side.BUY;
        send(context, leg1, leg1Side, "OPEN");
        send(context, leg2, leg2Side, "OPEN");
    }

    private void closePair(StrategyContext context, MarketDataMessage leg1,
                           MarketDataMessage leg2, boolean wasLong, int qty) {
        Side leg1Side = wasLong ? Side.SELL : Side.BUY;
        Side leg2Side = wasLong ? Side.BUY : Side.SELL;
        send(context, leg1, leg1Side, "CLOSE", qty);
        send(context, leg2, leg2Side, "CLOSE", qty);
    }

    private void send(StrategyContext context, MarketDataMessage message, Side side, String offset) {
        send(context, message, side, offset, config.orderQty());
    }

    private void send(StrategyContext context, MarketDataMessage message, Side side,
                      String offset, int qty) {
        double price = side == Side.BUY ? message.askPrices()[0] : message.bidPrices()[0];
        if (price <= 0) {
            return;
        }
        context.sendOrder(new OrderIntent(config.strategyId(), message.instrumentId(),
            side, price, qty, false, TimeInForce.DAY, offset));
    }

    private static double mid(MarketDataMessage message) {
        double bid = message.bidPrices().length == 0 ? 0 : message.bidPrices()[0];
        double ask = message.askPrices().length == 0 ? 0 : message.askPrices()[0];
        if (bid <= 0 || ask <= 0) {
            return 0;
        }
        return (bid + ask) / 2;
    }
}
