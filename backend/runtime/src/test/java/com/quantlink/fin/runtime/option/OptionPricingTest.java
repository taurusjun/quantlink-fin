package com.quantlink.fin.runtime.option;

import org.junit.jupiter.api.Test;

import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionPricingTest {
    @Test
    void parsesYymmExpiry() {
        assertEquals(YearMonth.of(2026, 12), OptionPricing.expiryMonth(2612));
        assertEquals(YearMonth.of(2026, 12), OptionPricing.expiryMonth(202612));
    }

    @Test
    void putCallParity() {
        double forward = 100;
        double strike = 100;
        double years = 0.5;
        double rate = 0.02;
        double vol = 0.2;
        double call = OptionPricing.price(forward, strike, years, rate, vol, true);
        double put = OptionPricing.price(forward, strike, years, rate, vol, false);
        double expected = Math.exp(-rate * years) * (forward - strike);
        assertEquals(expected, call - put, 1e-10);
    }

    @Test
    void impliedVolRoundTrip() {
        double forward = 918.42;
        double strike = 920;
        double years = 0.15;
        double rate = 0.02;
        double vol = 0.18;
        double call = OptionPricing.price(forward, strike, years, rate, vol, true);
        double solved = OptionPricing.impliedVol(call, forward, strike, years, rate, true);
        assertTrue(Math.abs(solved - vol) < 1e-6, "solved=" + solved);
    }

    @Test
    void greeksHaveExpectedSigns() {
        OptionPricing.Greeks call = OptionPricing.greeks(918.42, 920, 0.15, 0.02, 0.18, true);
        OptionPricing.Greeks put = OptionPricing.greeks(918.42, 920, 0.15, 0.02, 0.18, false);
        assertTrue(call.delta() > 0 && call.delta() < 1);
        assertTrue(put.delta() < 0 && put.delta() > -1);
        assertTrue(call.vega() > 0);
        assertTrue(call.gamma() > 0);
    }
}
