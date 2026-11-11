package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.IndicatorMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IndicatorEnginePairScopeTest {
    private final StrategyCenterMapper strategies = mock(StrategyCenterMapper.class);
    private final IndicatorEngine engine = new IndicatorEngine(
        mock(IndicatorMapper.class), strategies, mock(MarketDataBroadcaster.class),
        mock(StrategySignalService.class), mock(SystemAlertMapper.class));

    {
        when(strategies.findInstrument("ag2612")).thenReturn(Map.of("exchange", "SHFE"));
        when(strategies.findInstrument("au2612")).thenReturn(Map.of("exchange", "SHFE"));
    }

    @Test
    void pairSpreadUsesOnlyTheStrategysOwnVenue() {
        when(strategies.findStrategy("PAIR-A"))
            .thenReturn(Map.of("bound_counterparty_id", "SIMVENUE"));

        engine.onTick(tick("ag2612", 100.0), "SIMVENUE", "SHFE");
        engine.onTick(tick("au2612", 50.0), "SIMVENUE", "SHFE");
        // Same instrument on another venue must not leak into this strategy.
        engine.onTick(tick("au2612", 999.0), "SIMNOW", "SHFE");

        assertEquals(50.0, engine.pairSpread("ag2612/au2612", "PAIR-A"));
    }

    @Test
    void sameInstrumentOnAnotherExchangeDoesNotLeak() {
        when(strategies.findStrategy("PAIR-D"))
            .thenReturn(Map.of("bound_counterparty_id", "SIMVENUE"));

        engine.onTick(tick("ag2612", 100.0), "SIMVENUE", "SHFE");
        engine.onTick(tick("au2612", 50.0), "SIMVENUE", "SHFE");
        engine.onTick(tick("au2612", 999.0), "SIMVENUE", "INE");

        assertEquals(50.0, engine.pairSpread("ag2612/au2612", "PAIR-D"));
    }

    @Test
    void unboundOrUnknownStrategyStaysStale() {
        when(strategies.findStrategy("PAIR-B")).thenReturn(Map.of());

        engine.onTick(tick("ag2612", 100.0), "SIMVENUE", "SHFE");
        engine.onTick(tick("au2612", 50.0), "SIMVENUE", "SHFE");

        assertNull(engine.pairSpread("ag2612/au2612", "PAIR-B"));
        assertNull(engine.pairSpread("ag2612/au2612", null));
        assertNull(engine.pairSpread("ag2612", "PAIR-B"));
    }

    @Test
    void tickOlderThanTtlMakesThePairStale() {
        when(strategies.findStrategy("PAIR-E"))
            .thenReturn(Map.of("bound_counterparty_id", "SIMVENUE"));
        long now = System.currentTimeMillis();

        engine.onTick(tickAt("ag2612", 100.0, now - 120_000), "SIMVENUE", "SHFE");
        engine.onTick(tickAt("au2612", 50.0, now), "SIMVENUE", "SHFE");

        assertNull(engine.pairSpread("ag2612/au2612", "PAIR-E"));
    }

    @Test
    void missingLegStaysStale() {
        when(strategies.findStrategy("PAIR-C"))
            .thenReturn(Map.of("bound_counterparty_id", "SIMVENUE"));
        engine.onTick(tick("ag2612", 100.0), "SIMVENUE", "SHFE");

        assertNull(engine.pairSpread("ag2612/au2612", "PAIR-C"));
    }

    private static MarketDataService.Tick tick(String instrument, double price) {
        return tickAt(instrument, price, System.currentTimeMillis());
    }

    private static MarketDataService.Tick tickAt(String instrument, double price, long ts) {
        return new MarketDataService.Tick(instrument, price, price - 0.01, price + 0.01,
            1, 1, ts, "aeron", 0);
    }
}
