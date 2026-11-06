package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.engine.RuntimeEngine;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SimpleHedgingStrategyTest {
    @Test
    void sellsFuturesWhenPortfolioDeltaIsPositive() {
        Portfolio portfolio = new Portfolio(1_000_000);
        portfolio.applyFill("au2612C920", Side.BUY, 15.82, 10, 0);

        List<OrderIntent> intents = new ArrayList<>();
        SimpleHedgingStrategy strategy = new SimpleHedgingStrategy(
            new SimpleHedgingStrategy.Config("hedge", "au2612", 3, 10),
            Map.of("au2612C920", 0.5, "au2612", 1.0)
        );
        RuntimeEngine engine = new RuntimeEngine(portfolio, List.of(), List.of(strategy), intents::add);
        engine.start();
        engine.onMarketData(new MarketDataMessage(
            "au2612", 1L, 918.42, 0, 0,
            new double[]{918.40, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
            new double[]{918.44, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
            false
        ));

        assertEquals(1, intents.size());
        assertEquals(Side.SELL, intents.get(0).side());
        assertEquals(5, intents.get(0).qty());
        assertEquals(918.40, intents.get(0).price(), 1e-9);
    }
}
