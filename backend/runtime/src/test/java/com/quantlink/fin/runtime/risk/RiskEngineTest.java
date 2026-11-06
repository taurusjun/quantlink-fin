package com.quantlink.fin.runtime.risk;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiskEngineTest {
    private static final MarketDataMessage MD = new MarketDataMessage(
        "au2612", 1L, 918.42, 0, 0,
        new double[]{918.4, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
        new double[]{918.44, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false
    );

    @Test
    void rejectsLargeOrder() {
        RiskEngine risk = new RiskEngine(new RiskEngine.Limits(5, 100, 0.05));
        assertFalse(risk.check(intent(Side.BUY, 918.42, 6), new Portfolio(1_000_000), MD).allowed());
    }

    @Test
    void rejectsPositionLimit() {
        Portfolio portfolio = new Portfolio(1_000_000);
        portfolio.applyFill("au2612", Side.BUY, 918.42, 5, 0);
        RiskEngine risk = new RiskEngine(new RiskEngine.Limits(10, 5, 0.05));
        assertFalse(risk.check(intent(Side.BUY, 918.42, 1), portfolio, MD).allowed());
    }

    @Test
    void rejectsPriceDeviation() {
        RiskEngine risk = new RiskEngine(new RiskEngine.Limits(10, 100, 0.01));
        assertFalse(risk.check(intent(Side.BUY, 950, 1), new Portfolio(1_000_000), MD).allowed());
    }

    @Test
    void acceptsNormalOrder() {
        RiskEngine risk = new RiskEngine(new RiskEngine.Limits(10, 100, 0.05));
        assertTrue(risk.check(intent(Side.BUY, 918.42, 2), new Portfolio(1_000_000), MD).allowed());
    }

    private static OrderIntent intent(Side side, double price, int qty) {
        return new OrderIntent("test", "au2612", side, price, qty, false,
            com.quantlink.fin.runtime.order.TimeInForce.DAY);
    }
}
