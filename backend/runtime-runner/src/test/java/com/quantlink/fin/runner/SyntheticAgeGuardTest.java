package com.quantlink.fin.runner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyntheticAgeGuardTest {
    @Test
    void staleSyntheticTicksAreSkippedButCtpTicksAreNot() {
        long now = System.currentTimeMillis();
        long twoMinutesAgo = now - 120_000;
        long nowNanos = now * 1_000_000L;
        long oldNanos = twoMinutesAgo * 1_000_000L;

        assertTrue(AeronMarketData.isStaleSynthetic(oldNanos, true, now));
        assertFalse(AeronMarketData.isStaleSynthetic(nowNanos, true, now));
        // Real CTP ticks can legitimately be minutes old in the test venue.
        assertFalse(AeronMarketData.isStaleSynthetic(oldNanos, false, now));
    }
}
