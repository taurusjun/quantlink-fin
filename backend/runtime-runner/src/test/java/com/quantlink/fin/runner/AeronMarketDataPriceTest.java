package com.quantlink.fin.runner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AeronMarketDataPriceTest {
    @Test
    void ctpEmptyLevelSentinelBecomesZero() {
        assertEquals(0.0, AeronMarketData.price(Double.MAX_VALUE));
        assertEquals(0.0, AeronMarketData.price(Double.NaN));
        assertEquals(0.0, AeronMarketData.price(Double.POSITIVE_INFINITY));
        assertEquals(0.0, AeronMarketData.price(-1));
        assertEquals(0.0, AeronMarketData.price(0));
        assertEquals(870.02, AeronMarketData.price(870.02));
    }

    @Test
    void depthArraysAreSanitized() {
        double[] prices = AeronMarketData.prices(
            new double[]{1075.16, Double.MAX_VALUE, Double.NaN, 0, 1070});
        assertArrayEquals(new double[]{1075.16, 0, 0, 0, 1070}, prices);
        assertArrayEquals(new double[]{0}, AeronMarketData.prices(null));
        assertArrayEquals(new double[]{0}, AeronMarketData.prices(new double[0]));
    }

    @Test
    void negativeQuantitiesBecomeZero() {
        assertArrayEquals(new int[]{3, 0, 5},
            AeronMarketData.quantities(new int[]{3, -2, 5}, 3));
        assertArrayEquals(new int[]{0, 0},
            AeronMarketData.quantities(null, 2));
        assertArrayEquals(new int[]{7, 0},
            AeronMarketData.quantities(new int[]{7}, 2));
    }
}
