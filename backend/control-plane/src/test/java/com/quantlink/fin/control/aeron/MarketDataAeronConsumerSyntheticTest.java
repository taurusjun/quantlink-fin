package com.quantlink.fin.control.aeron;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketDataAeronConsumerSyntheticTest {
    @Test
    void onlySyntheticBacklogIsDropped() {
        long now = System.currentTimeMillis();
        long old = (now - 120_000) * 1_000_000L;
        long fresh = now * 1_000_000L;

        assertTrue(MarketDataAeronConsumer.staleSynthetic(old, true, now));
        assertFalse(MarketDataAeronConsumer.staleSynthetic(fresh, true, now));
        assertFalse(MarketDataAeronConsumer.staleSynthetic(old, false, now));
    }
}
