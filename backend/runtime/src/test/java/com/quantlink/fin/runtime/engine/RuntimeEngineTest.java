package com.quantlink.fin.runtime.engine;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.indicator.EwmaIndicator;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.runtime.strategy.Strategy;
import com.quantlink.fin.runtime.strategy.StrategyContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeEngineTest {
    @Test
    void marketDataDrivesIndicatorAndStrategy() {
        EwmaIndicator ewma = new EwmaIndicator("ewma", 0.5);
        List<OrderIntent> intents = new ArrayList<>();
        Strategy strategy = new Strategy() {
            @Override
            public String id() {
                return "test";
            }

            @Override
            public void onMarketData(StrategyContext context, MarketDataMessage message) {
                double value = context.indicator("ewma", message.instrumentId());
                if (value > 105) {
                    context.sendOrder(new OrderIntent("test", message.instrumentId(),
                        Side.BUY, message.askPrices()[0], 1, false, TimeInForce.DAY));
                }
            }
        };

        RuntimeEngine engine = new RuntimeEngine(new Portfolio(1_000_000), List.of(ewma), List.of(strategy), intents::add);
        engine.start();
        engine.onMarketData(md("au2612", 100, 101));
        assertEquals(100.5, ewma.value("au2612"), 1e-9);
        assertTrue(intents.isEmpty());

        engine.onMarketData(md("au2612", 110, 111));
        assertEquals(105.5, ewma.value("au2612"), 1e-9);
        assertEquals(1, intents.size());
        assertEquals(111.0, intents.get(0).price(), 1e-9);
        assertEquals(2, engine.tickCount());
    }

    private static MarketDataMessage md(String id, double bid, double ask) {
        return new MarketDataMessage(id, 1L, (bid + ask) / 2, 0, 0,
            new double[]{bid, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false);
    }
}
