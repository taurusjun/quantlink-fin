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
            IndicatorCanonicalizer.ema("SIMGUOSHENG", "SHFE", "au2612", "1m", 13).indicatorId());
    }

    @Test
    void canonicalBytesAndShaAreStableAcrossCalls() {
        var a = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        var b = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        assertEquals(a.serialized(), b.serialized());
        assertEquals(64, a.specHash().length());
        assertEquals(a.specHash(),
            IndicatorCanonicalizer.sha256Hex(a.serialized().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void unicodeCounterpartyIsCanonicalAndDistinct() {
        var a = IndicatorCanonicalizer.ema("模拟柜台", "SHFE", "au2612", "1m", 13);
        var b = IndicatorCanonicalizer.ema("模拟柜台", "SHFE", "au2612", "1m", 13);
        assertEquals(a.specHash(), b.specHash());
        assertTrue(a.serialized().contains("模拟柜台"));
    }

    @Test
    void oneDayTimeframeIsValid() {
        var spec = IndicatorCanonicalizer.ema("SIMNOW", "SHFE", "au2612", "1d", 13);
        assertTrue(spec.serialized().contains("\"timeframe\":\"1d\""));
    }
}
