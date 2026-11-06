package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;

import java.util.Map;

public final class SimpleHedgingStrategy implements Strategy {
    public record Config(
        String strategyId,
        String hedgeInstrumentId,
        double deltaThreshold,
        int maxOrderQty
    ) {
        public Config {
            if (deltaThreshold <= 0 || maxOrderQty <= 0) {
                throw new IllegalArgumentException("threshold/maxOrderQty must be positive");
            }
        }
    }

    private final Config config;
    private final Map<String, Double> deltas;

    public SimpleHedgingStrategy(Config config, Map<String, Double> deltas) {
        this.config = config;
        this.deltas = Map.copyOf(deltas);
    }

    @Override
    public String id() {
        return config.strategyId();
    }

    @Override
    public void onMarketData(StrategyContext context, MarketDataMessage message) {
        if (!config.hedgeInstrumentId().equals(message.instrumentId())) {
            return;
        }
        double netDelta = context.portfolio().netDelta(deltas);
        if (Math.abs(netDelta) <= config.deltaThreshold()) {
            return;
        }
        int qty = Math.min(config.maxOrderQty(), (int) Math.ceil(Math.abs(netDelta)));
        Side side = netDelta > 0 ? Side.SELL : Side.BUY;
        double price = side == Side.BUY ? message.askPrices()[0] : message.bidPrices()[0];
        if (price <= 0) {
            return;
        }
        context.sendOrder(new OrderIntent(config.strategyId(), config.hedgeInstrumentId(),
            side, price, qty, false, TimeInForce.DAY));
    }
}
