package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.indicator.Indicator;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.portfolio.Portfolio;

import java.util.Map;
import java.util.function.Supplier;

public final class StrategyContext {
    private final Portfolio portfolio;
    private final Map<String, Indicator> indicators;
    private final Map<String, MarketDataMessage> marketData;
    private final OrderSink orderSink;

    public StrategyContext(
        Portfolio portfolio,
        Map<String, Indicator> indicators,
        Map<String, MarketDataMessage> marketData,
        OrderSink orderSink
    ) {
        this.portfolio = portfolio;
        this.indicators = indicators;
        this.marketData = marketData;
        this.orderSink = orderSink;
    }

    public Portfolio portfolio() {
        return portfolio;
    }

    public double indicator(String indicatorId, String instrumentId) {
        Indicator indicator = indicators.get(indicatorId);
        return indicator == null ? Double.NaN : indicator.value(instrumentId);
    }

    public MarketDataMessage marketData(String instrumentId) {
        return marketData.get(instrumentId);
    }

    public void sendOrder(OrderIntent intent) {
        orderSink.send(intent);
    }

    public void sendOrder(Supplier<OrderIntent> supplier) {
        sendOrder(supplier.get());
    }
}
