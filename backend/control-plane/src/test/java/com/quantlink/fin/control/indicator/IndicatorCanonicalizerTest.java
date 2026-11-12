package com.quantlink.fin.control.indicator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndicatorCanonicalizerTest {
    @Test
    void sameSpecProducesSameIdAndHash() {
        var a = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        var b = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        assertEquals(a.indicatorId(), b.indicatorId());
        assertEquals(a.specHash(), b.specHash());
        assertTrue(a.indicatorId().matches("ik1_[0-9a-hjkmnp-tv-z]{26}"));
    }

    @Test
    void periodAndCounterpartyChangeId() {
        var base = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        assertNotEquals(base.indicatorId(),
            IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1m", 21).indicatorId());
        assertNotEquals(base.indicatorId(),
            IndicatorCanonicalizer.ema("SIMSHENGLI", "SHFE", "au2612", "1m", 13).indicatorId());
    }

    @Test
    void oneDayTimeframeIsValid() {
        var spec = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1d", 13);
        assertTrue(spec.serialized().contains("\"timeframe\":\"1d\""));
    }
}
