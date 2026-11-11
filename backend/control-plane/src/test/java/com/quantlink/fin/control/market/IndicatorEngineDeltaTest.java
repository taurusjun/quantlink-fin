package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.IndicatorMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IndicatorEngineDeltaTest {
    private final StrategyCenterMapper strategies = mock(StrategyCenterMapper.class);
    private final IndicatorEngine engine = new IndicatorEngine(
        mock(IndicatorMapper.class), strategies, mock(MarketDataBroadcaster.class),
        mock(StrategySignalService.class), mock(SystemAlertMapper.class));

    @Test
    void futuresDeltaIsNetLotsAcrossBooks() {
        when(strategies.findInstrument("au2612"))
            .thenReturn(Map.of("instrument_type", "FUTURE"));
        when(strategies.listPositions("S1")).thenReturn(List.of(
            Map.of("instrument_id", "au2612", "long_qty", 3, "short_qty", 1),
            Map.of("instrument_id", "au2612", "long_qty", 1, "short_qty", 0),
            Map.of("instrument_id", "ag2612", "long_qty", 9, "short_qty", 0)));

        assertEquals(3.0, engine.delta("S1", "au2612"));
    }

    @Test
    void optionDeltaUsesScopedUnderlyingAndConfig() {
        when(strategies.findInstrument("au2612C920"))
            .thenReturn(Map.of("instrument_type", "OPTION"));
        when(strategies.findInstrument("au2612"))
            .thenReturn(Map.of("instrument_type", "FUTURE", "exchange", "SHFE"));
        when(strategies.findStrategy("S2")).thenReturn(Map.of(
            "bound_counterparty_id", "SIMVENUE",
            "config_json", "{\"strike\":920,\"years\":0.05,\"rate\":0.02,"
                + "\"iv\":0.18,\"call\":true,\"underlying\":\"au2612\"}"));
        when(strategies.listPositions("S2")).thenReturn(List.of(
            Map.of("instrument_id", "au2612C920", "long_qty", 2, "short_qty", 0)));
        engine.onTick(new MarketDataService.Tick("au2612", 1000, 999, 1001, 1, 1,
            System.currentTimeMillis(), "aeron", 0), "SIMVENUE", "SHFE");

        Double delta = engine.delta("S2", "au2612C920");
        assertNotNull(delta);
        assertTrue(delta > 0 && delta < 2, "call delta per unit between 0 and 1");
    }

    @Test
    void missingPositionAndUnknownInstrumentStaySafe() {
        when(strategies.findInstrument("au2612"))
            .thenReturn(Map.of("instrument_type", "FUTURE"));
        when(strategies.listPositions("S3")).thenReturn(List.of());
        assertEquals(0.0, engine.delta("S3", "au2612"));
        assertNull(engine.delta(null, "au2612"));
    }
}
