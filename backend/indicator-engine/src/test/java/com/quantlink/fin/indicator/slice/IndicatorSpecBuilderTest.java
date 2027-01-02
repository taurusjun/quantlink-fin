package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndicatorSpecBuilderTest {
    @Test
    void sameCanonicalSpecProducesSameId() {
        IndicatorSpec a = IndicatorSpecBuilder.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        IndicatorSpec b = IndicatorSpecBuilder.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        assertEquals(a.indicatorId(), b.indicatorId());
        assertTrue(a.indicatorId().matches("ik1_[0-9a-hjkmnp-tv-z]{26}"));
    }

    @Test
    void periodChangeProducesNewId() {
        IndicatorSpec a = IndicatorSpecBuilder.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        IndicatorSpec b = IndicatorSpecBuilder.ema("SIMNOW", "SHFE", "au2612", "1m", 21);
        assertNotEquals(a.indicatorId(), b.indicatorId());
    }

    @Test
    void counterpartyAndInstrumentArePartOfIdentity() {
        IndicatorSpec a = IndicatorSpecBuilder.ema("SIMNOW", "SHFE", "au2612", "1m", 13);
        IndicatorSpec b = IndicatorSpecBuilder.ema("SIMGUOSHENG", "SHFE", "au2612", "1m", 13);
        IndicatorSpec c = IndicatorSpecBuilder.ema("SIMNOW", "SHFE", "ag2612", "1m", 13);
        assertNotEquals(a.indicatorId(), b.indicatorId());
        assertNotEquals(a.indicatorId(), c.indicatorId());
    }

    @Test
    void canonicalBytesAreStable() {
        assertEquals(
            "{\"counterpartyId\":\"SIMNOW\",\"exchange\":\"SHFE\",\"instrumentId\":\"au2612\","
                + "\"operatorCode\":\"EMA\",\"operatorVersion\":1,\"params\":{\"period\":13},"
                + "\"timeframe\":\"1m\"}",
            IndicatorSpecBuilder.canonicalEma("SIMNOW", "SHFE", "au2612", "1m", 13));
    }
}
