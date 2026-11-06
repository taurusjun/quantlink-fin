package com.quantlink.fin.runtime.indicator;

import com.quantlink.fin.aeron.MarketDataMessage;

import java.util.HashMap;
import java.util.Map;

public final class EwmaIndicator implements Indicator {
    private final String id;
    private final double alpha;
    private final Map<String, Double> values = new HashMap<>();

    public EwmaIndicator(String id, double alpha) {
        if (alpha <= 0 || alpha > 1) {
            throw new IllegalArgumentException("alpha must be in (0,1]");
        }
        this.id = id;
        this.alpha = alpha;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public void onMarketData(MarketDataMessage message) {
        double price = message.lastPrice();
        if (price <= 0) {
            return;
        }
        values.compute(message.instrumentId(), (key, previous) ->
            previous == null ? price : previous + alpha * (price - previous));
    }

    @Override
    public double value(String instrumentId) {
        return values.getOrDefault(instrumentId, Double.NaN);
    }
}
