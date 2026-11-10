package com.quantlink.fin.runtime.portfolio;

import com.quantlink.fin.runtime.order.Side;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortfolioTest {
    @Test
    void appliesFillsAndComputesDeltaVega() {
        Portfolio portfolio = new Portfolio(1_000_000);
        portfolio.applyFill("au2612", Side.BUY, 918.42, 2, 0);
        portfolio.applyFill("au2612C920", Side.SELL, 15.82, 4, 0);

        assertEquals(2, portfolio.position("au2612").netQty());
        assertEquals(-4, portfolio.position("au2612C920").netQty());
        assertEquals(1_000_000 - 2 * 918.42 + 4 * 15.82, portfolio.cash(), 1e-9);

        double delta = portfolio.netDelta(Map.of("au2612", 1.0, "au2612C920", 0.45));
        assertEquals(2.0 - 4 * 0.45, delta, 1e-9);
        double vega = portfolio.netVega(Map.of("au2612", 0.0, "au2612C920", 120.0));
        assertEquals(-480.0, vega, 1e-9);
    }

    @Test
    void reportsUnmarkedPositionsSoPnlCanBeMarkedStale() {
        Portfolio portfolio = new Portfolio(1_000_000);
        portfolio.applyFill("ag2612", Side.BUY, 11800, 1, 0);
        assertFalse(portfolio.allMarked(), "open position without a mark is not marked");

        portfolio.mark("ag2612", 11810);
        assertTrue(portfolio.allMarked());

        portfolio.applyFill("ag2612", Side.SELL, 11810, 1, 0);
        assertTrue(portfolio.allMarked(), "flat positions do not need a mark");
    }
}
