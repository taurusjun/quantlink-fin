package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;

public final class OptionQuotingStrategy implements Strategy {
    public record Config(
        String strategyId,
        String optionId,
        String underlyingId,
        double strike,
        double years,
        double rate,
        double iv,
        boolean call,
        double tickSize,
        int quoteWidthTicks,
        int maxPosition,
        double positionSkewTicks
    ) {
        public Config {
            if (tickSize <= 0 || quoteWidthTicks <= 0 || maxPosition <= 0) {
                throw new IllegalArgumentException("tick/width/maxPosition must be positive");
            }
        }
    }

    private final Config config;
    private double lastBid = Double.NaN;
    private double lastAsk = Double.NaN;

    public OptionQuotingStrategy(Config config) {
        this.config = config;
    }

    @Override
    public String id() {
        return config.strategyId();
    }

    @Override
    public void onMarketData(StrategyContext context, MarketDataMessage message) {
        MarketDataMessage underlying = context.marketData(config.underlyingId());
        if (underlying == null || underlying.lastPrice() <= 0) {
            return;
        }
        double theo = OptionPricing.price(
            underlying.lastPrice(), config.strike(), config.years(), config.rate(), config.iv(), config.call());
        int netPos = context.portfolio().position(config.optionId()).netQty();
        double skew = -netPos * config.positionSkewTicks() * config.tickSize();
        double half = config.quoteWidthTicks() * config.tickSize() / 2.0;
        double bid = round(Math.max(config.tickSize(), theo - half + skew));
        double ask = round(theo + half + skew);
        if (bid >= ask) {
            return;
        }
        if (bid == lastBid && ask == lastAsk) {
            return;
        }
        lastBid = bid;
        lastAsk = ask;

        if (netPos < config.maxPosition()) {
            context.sendOrder(new OrderIntent(config.strategyId(), config.optionId(),
                Side.BUY, bid, 1, false, TimeInForce.DAY));
        }
        if (netPos > -config.maxPosition()) {
            context.sendOrder(new OrderIntent(config.strategyId(), config.optionId(),
                Side.SELL, ask, 1, false, TimeInForce.DAY));
        }
    }

    private double round(double price) {
        return Math.round(price / config.tickSize()) * config.tickSize();
    }
}
