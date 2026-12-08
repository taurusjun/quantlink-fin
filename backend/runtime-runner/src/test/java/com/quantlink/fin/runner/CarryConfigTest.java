package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.carry.CarryCurveModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarryConfigTest {
    private static final String FULL = """
        {
          "product": "AG", "productName": "白银", "rate": 0.02, "autoQuote": true,
          "quoteQty": 2, "maxPositionPerContract": 4, "minQuotes": 6, "maxSpreadTicks": 30,
          "expiries": [
            {"expiry": 2702, "underlyingId": "ag2702", "pivotShiftVolPt": 0.5,
             "contracts": {"ag2702C14000": {"thetaVolPt": 0.3, "bandWidthMult": 1.25}}},
            {"expiry": 2703, "underlyingId": "ag2703"}
          ]
        }
        """;

    @Test
    void parsesEveryParameterOfTheVersionBlock() {
        CarryConfig config = CarryConfig.parse(FULL);

        assertEquals("AG", config.product());
        assertEquals("白银", config.productName());
        assertEquals(0.02, config.rate());
        assertTrue(config.autoQuote());
        assertEquals(2, config.quoteQty());
        assertEquals(4, config.maxPositionPerContract());
        assertEquals(6, config.minQuotes());
        assertEquals(30, config.maxSpreadTicks());
        assertEquals(2, config.expiries().size());
        CarryConfig.Expiry first = config.expiries().get(0);
        assertEquals(2702, first.expiry());
        assertEquals("ag2702", first.underlyingId());
        assertEquals(0.5, first.params().pivotShiftVolPt());
        assertEquals(0.3, first.params().override("ag2702C14000").thetaVolPt());
        assertEquals(1.25, first.params().override("ag2702C14000").bandWidthMult());
        CarryConfig.Expiry second = config.expiries().get(1);
        assertEquals(0.0, second.params().pivotShiftVolPt());
        assertTrue(second.params().contracts().isEmpty());
    }

    @Test
    void defaultsAreConservative() {
        CarryConfig config = CarryConfig.parse(
            "{\"product\":\"CU\",\"expiries\":[{\"expiry\":2702,\"underlyingId\":\"cu2702\"}]}");

        assertEquals("CU", config.productName());
        assertFalse(config.autoQuote(), "quoting is opt-in");
        assertEquals(1, config.quoteQty());
        assertEquals(CarryCurveModel.DEFAULT_MIN_QUOTES, config.minQuotes());
        assertEquals(CarryCurveModel.DEFAULT_MAX_SPREAD_TICKS, config.maxSpreadTicks());
    }

    @Test
    void rejectsConfigsTheRunnerCannotTrade() {
        assertThrows(IllegalArgumentException.class, () -> CarryConfig.parse("{}"));
        assertThrows(IllegalArgumentException.class,
            () -> CarryConfig.parse("{\"product\":\"AG\",\"expiries\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> CarryConfig.parse(
            "{\"product\":\"AG\",\"expiries\":[{\"expiry\":2702}]}"));
        assertThrows(IllegalArgumentException.class, () -> CarryConfig.parse(
            "{\"product\":\"AG\",\"expiries\":[{\"expiry\":2702,\"underlyingId\":\"ag2702\"},"
                + "{\"expiry\":2702,\"underlyingId\":\"ag2703\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> CarryConfig.parse(
            "{\"product\":\"AG\",\"expiries\":[{\"expiry\":2713,\"underlyingId\":\"ag2702\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> CarryConfig.parse(
            "{\"product\":\"AG\",\"expiries\":[{\"expiry\":2702,\"underlyingId\":\"ag2702\","
                + "\"pivotShiftVolPt\":99}]}"));
        assertThrows(IllegalArgumentException.class, () -> CarryConfig.parse(
            "{\"product\":\"AG\",\"expiries\":[{\"expiry\":2702,\"underlyingId\":\"ag2702\","
                + "\"contracts\":{\"a\":{\"bandWidthMult\":0}}}]}"));
        assertThrows(IllegalArgumentException.class,
            () -> CarryConfig.parse("{\"product\":\"AG\",\"quoteQty\":0,"));
    }

    @Test
    void quotesAreAlignedToTheInstrumentTickAwayFromTheTheoretical() {
        assertEquals(124.0, CarryVolRunner.floorTick(124.04, 0.5));
        assertEquals(124.5, CarryVolRunner.ceilTick(124.06, 0.5));
        assertEquals(0.5, CarryVolRunner.floorTick(0.1, 0.5), "never quotes below one tick");
    }
}
