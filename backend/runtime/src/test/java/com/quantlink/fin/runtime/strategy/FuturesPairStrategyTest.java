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

class FuturesPairStrategyTest {
    @Test
    void opensBothLegsWhenSpreadIsBelowAverage() {
        FuturesPairStrategy strategy = new FuturesPairStrategy(new FuturesPairStrategy.Config(
            "pair", "ag2612", "ag2706", 1, 1, 105, 0.5,
            1000, 1, 0.1, 1, 1, 0));
        List<OrderIntent> orders = new ArrayList<>();
        RuntimeEngine engine = new RuntimeEngine(new Portfolio(1_000_000), List.of(),
            List.of(strategy), orders::add);

        engine.onMarketData(message("ag2706", 1, 2));
        engine.onMarketData(message("ag2612", 101, 102));

        assertEquals(2, orders.size());
        assertEquals("ag2612", orders.get(0).instrumentId());
        assertEquals(Side.BUY, orders.get(0).side());
        assertEquals("OPEN", orders.get(0).offset());
        assertEquals("ag2706", orders.get(1).instrumentId());
        assertEquals(Side.SELL, orders.get(1).side());
        assertEquals("OPEN", orders.get(1).offset());
    }

    private static MarketDataMessage message(String id, double bid, double ask) {
        return new MarketDataMessage(id, 1L, (bid + ask) / 2, 0, 0,
            new double[]{bid, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false);
    }
}
