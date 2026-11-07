package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;

/**
 * Java two-leg futures spread strategy.
 *
 * Shape mirrors quantlink-trading's PairwiseArbStrategy:
 *   spread = mid(leg1) - priceRatio * mid(leg2)
 *   avg    = EWMA(spread)
 *   flat: enter when spread is far from avg
 *   open: exit when spread returns
 *   AVG_SPREAD_AWAY: close and stop adding risk
 *
 * Phase-2 execution shape:
 *   leg1 is placed passively (DAY)
 *   once leg1 fills, leg2 is sent as FAK hedge with slop
 *   closeout sends both legs with CLOSE offsets
 *
 * A production version still needs daily_init/fee.csv validation, full
 * two-leg order maps, cancel/replace and exchange closeout rules.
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
        long cooldownMillis,
        double slopTicks,
        long hedgeTimeoutMillis
    ) {
        public Config(String strategyId, String leg1, String leg2, double priceRatio,
                      double tickSize, double dailyInitAvg, double alpha,
                      double avgSpreadAway, double entrySpread, double exitSpread,
                      int orderQty, int maxPairPosition, long cooldownMillis) {
            this(strategyId, leg1, leg2, priceRatio, tickSize, dailyInitAvg, alpha,
                avgSpreadAway, entrySpread, exitSpread, orderQty, maxPairPosition,
                cooldownMillis, 0.5, 5000);
        }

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

    public record Snapshot(String leg1, String leg2, double priceRatio,
                           double spread, double avg, double leg1Bid, double leg1Ask,
                           double leg2Bid, double leg2Ask, int leg1Net, int leg2Net,
                           int pairPosition, double entrySpread, double exitSpread,
                           double avgSpreadAway, double tickSize,
                           boolean entryPending, String entrySide) {
    }

    private final Config config;
    private double avg;
    private boolean initialized;
    private long cooldownUntil;
    private double spread;
    private double leg1Bid;
    private double leg1Ask;
    private double leg2Bid;
    private double leg2Ask;
    private int leg1Net;
    private int leg2Net;
    private int pairPosition;
    private boolean entryLongPending;
    private boolean entryShortPending;
    private long entrySentAt;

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
        leg1Bid = leg1.bidPrices()[0];
        leg1Ask = leg1.askPrices()[0];
        leg2Bid = leg2.bidPrices()[0];
        leg2Ask = leg2.askPrices()[0];
        spread = mid1 - config.priceRatio() * mid2;
        if (!initialized) {
            avg = spread;
            initialized = true;
        } else {
            avg = (1 - config.alpha()) * avg + config.alpha() * spread;
        }

        long now = System.currentTimeMillis();
        leg1Net = context.portfolio().position(config.leg1()).netQty();
        leg2Net = context.portfolio().position(config.leg2()).netQty();
        int longPair = Math.min(leg1Net, -leg2Net);
        int shortPair = Math.min(-leg1Net, leg2Net);
        pairPosition = longPair > 0 ? longPair : -shortPair;

        boolean shock = Math.abs(spread - avg) > config.tickSize() * config.avgSpreadAway();
        if (shock) {
            if (longPair > 0 || shortPair > 0) {
                closePair(context, leg1, leg2, longPair > 0, Math.max(longPair, shortPair));
                cooldownUntil = now + config.cooldownMillis();
            }
            return;
        }

        // After leg1 entry, hedge leg2 as FAK once the leg1 position appears.
        if (entryLongPending || entryShortPending) {
            if (entryLongPending && leg1Net > 0) {
                hedgeLeg2(context, leg2, true);
                entryLongPending = false;
                cooldownUntil = now + config.cooldownMillis();
            } else if (entryShortPending && leg1Net < 0) {
                hedgeLeg2(context, leg2, false);
                entryShortPending = false;
                cooldownUntil = now + config.cooldownMillis();
            } else if (now - entrySentAt > config.hedgeTimeoutMillis()) {
                entryLongPending = false;
                entryShortPending = false;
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
        if (leg1Net == 0 && leg2Net == 0) {
            if (spread < avg - config.entrySpread()) {
                openLeg1(context, leg1, true);
                entryLongPending = true;
                entrySentAt = now;
                cooldownUntil = now + config.cooldownMillis();
            } else if (spread > avg + config.entrySpread()) {
                openLeg1(context, leg1, false);
                entryShortPending = true;
                entrySentAt = now;
                cooldownUntil = now + config.cooldownMillis();
            }
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(config.leg1(), config.leg2(), config.priceRatio(),
            spread, avg, leg1Bid, leg1Ask, leg2Bid, leg2Ask,
            leg1Net, leg2Net, pairPosition, config.entrySpread(),
            config.exitSpread(), config.avgSpreadAway(), config.tickSize(),
            entryLongPending || entryShortPending,
            entryLongPending ? "LONG" : entryShortPending ? "SHORT" : "");
    }

    private void openLeg1(StrategyContext context, MarketDataMessage leg1, boolean longSpread) {
        Side side = longSpread ? Side.BUY : Side.SELL;
        double price = longSpread ? leg1.bidPrices()[0] : leg1.askPrices()[0];
        send(context, leg1, side, "OPEN", config.orderQty(), TimeInForce.DAY, price);
    }

    private void hedgeLeg2(StrategyContext context, MarketDataMessage leg2, boolean longSpread) {
        Side side = longSpread ? Side.SELL : Side.BUY;
        double price = longSpread
            ? leg2.bidPrices()[0] - config.slopTicks() * config.tickSize()
            : leg2.askPrices()[0] + config.slopTicks() * config.tickSize();
        send(context, leg2, side, "OPEN", config.orderQty(), TimeInForce.FAK, price);
    }

    private void closePair(StrategyContext context, MarketDataMessage leg1,
                           MarketDataMessage leg2, boolean wasLong, int qty) {
        Side leg1Side = wasLong ? Side.SELL : Side.BUY;
        Side leg2Side = wasLong ? Side.BUY : Side.SELL;
        double leg1Price = wasLong ? leg1.bidPrices()[0] : leg1.askPrices()[0];
        double leg2Price = wasLong ? leg2.askPrices()[0] : leg2.bidPrices()[0];
        send(context, leg1, leg1Side, "CLOSE", qty, TimeInForce.FAK, leg1Price);
        send(context, leg2, leg2Side, "CLOSE", qty, TimeInForce.FAK, leg2Price);
    }

    private void send(StrategyContext context, MarketDataMessage message, Side side,
                      String offset, int qty, TimeInForce tif, double price) {
        if (price <= 0) {
            return;
        }
        context.sendOrder(new OrderIntent(config.strategyId(), message.instrumentId(),
            side, price, qty, false, tif, offset));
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
