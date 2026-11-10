package com.quantlink.fin.runtime.engine;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.indicator.Indicator;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.runtime.strategy.OrderSink;
import com.quantlink.fin.runtime.strategy.Strategy;
import com.quantlink.fin.runtime.strategy.StrategyContext;
import com.quantlink.fin.telemetry.NoopTelemetrySink;
import com.quantlink.fin.telemetry.TelemetryEvent;
import com.quantlink.fin.telemetry.TelemetrySink;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RuntimeEngine {
    private final Portfolio portfolio;
    private final Map<String, Indicator> indicators = new LinkedHashMap<>();
    private final Map<String, MarketDataMessage> marketData = new LinkedHashMap<>();
    private volatile List<Strategy> strategies;
    private final OrderSink orderSink;
    private final TelemetrySink telemetry;
    private final StrategyContext context;
    private long tickCount;

    public RuntimeEngine(Portfolio portfolio, List<Indicator> indicators, List<Strategy> strategies, OrderSink orderSink) {
        this(portfolio, indicators, strategies, orderSink, NoopTelemetrySink.INSTANCE);
    }

    public RuntimeEngine(Portfolio portfolio, List<Indicator> indicators, List<Strategy> strategies,
                         OrderSink orderSink, TelemetrySink telemetry) {
        this.portfolio = portfolio;
        this.telemetry = telemetry;
        for (Indicator indicator : indicators) {
            this.indicators.put(indicator.id(), indicator);
        }
        this.strategies = List.copyOf(strategies);
        this.orderSink = orderSink;
        this.context = new StrategyContext(portfolio, this.indicators, marketData, orderSink);
    }

    public void start() {
        strategies.forEach(s -> s.onStart(context));
    }

    /**
     * In-memory strategy swap. The old strategy receives onStop, the new one
     * receives the latest cached ticks and then onStart; the portfolio, order
     * sink and market-data cache stay in place. This is the hot-reload path.
     */
    public synchronized void replaceStrategies(List<Strategy> next) {
        List<Strategy> previous = strategies;
        previous.forEach(strategy -> strategy.onStop(context));
        List<Strategy> replacement = List.copyOf(next);
        strategies = replacement;
        for (MarketDataMessage tick : marketData.values()) {
            replacement.forEach(strategy -> strategy.onMarketData(context, tick));
        }
        replacement.forEach(strategy -> strategy.onStart(context));
    }

    public void onMarketData(MarketDataMessage message) {
        tickCount++;
        marketData.put(message.instrumentId(), message);
        telemetry.write(new TelemetryEvent.MarketDataTick(
            Instant.now(), message.instrumentId(), message.lastPrice(), message.volume(),
            message.openInterest(), message.synthetic(),
            first(message.bidPrices()), firstQty(message.bidQtys()),
            first(message.askPrices()), firstQty(message.askQtys()), "runtime"));
        for (Indicator indicator : indicators.values()) {
            indicator.onMarketData(message);
        }
        for (Strategy strategy : strategies) {
            strategy.onMarketData(context, message);
        }
    }

    public void onTimer(long nowNanos) {
        for (Strategy strategy : strategies) {
            strategy.onTimer(context, nowNanos);
        }
    }

    public void stop() {
        strategies.forEach(s -> s.onStop(context));
    }

    public Portfolio portfolio() {
        return portfolio;
    }

    public long tickCount() {
        return tickCount;
    }

    public StrategyContext context() {
        return context;
    }

    public OrderSink orderSink() {
        return orderSink;
    }

    private static double first(double[] values) {
        return values.length == 0 ? 0 : values[0];
    }

    private static int firstQty(int[] values) {
        return values.length == 0 ? 0 : values[0];
    }
}
