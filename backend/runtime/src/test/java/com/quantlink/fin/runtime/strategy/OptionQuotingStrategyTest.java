package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.engine.RuntimeEngine;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionQuotingStrategyTest {
    @Test
    void quotesBothSidesAroundTheo() {
        List<OrderIntent> intents = new ArrayList<>();
        OptionQuotingStrategy strategy = new OptionQuotingStrategy(new OptionQuotingStrategy.Config(
            "opt", "au2612C920", "au2612", 920, 0.15, 0.02, 0.18, true,
            0.02, 4, 5, 0.1
        ));
        RuntimeEngine engine = new RuntimeEngine(new Portfolio(1_000_000), List.of(), List.of(strategy), intents::add);
        engine.start();

        engine.onMarketData(md("au2612", 918.40, 918.44, 918.42));
        engine.onMarketData(md("au2612C920", 15.70, 15.80, 15.75));

        assertEquals(2, intents.size());
        OrderIntent buy = intents.stream().filter(i -> i.side() == Side.BUY).findFirst().orElseThrow();
        OrderIntent sell = intents.stream().filter(i -> i.side() == Side.SELL).findFirst().orElseThrow();
        assertTrue(buy.price() > 0);
        assertTrue(sell.price() > buy.price());
        assertEquals("au2612C920", buy.instrumentId());
        assertEquals(1, buy.qty());
    }

    private static MarketDataMessage md(String id, double bid, double ask, double last) {
        return new MarketDataMessage(id, 1L, last, 0, 0,
            new double[]{bid, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false);
    }
}
