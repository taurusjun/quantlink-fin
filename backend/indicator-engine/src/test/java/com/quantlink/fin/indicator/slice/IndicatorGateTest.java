package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndicatorGateTest {
    private static IndicatorGate.State state(IndicatorGate.EngineState engine,
                                             boolean lease, long token, long fence,
                                             IndicatorGate.ValueStatus status,
                                             long asOf, long now) {
        return new IndicatorGate.State(engine, lease, token, fence, status,
            token, fence, asOf, 5_000);
    }

    @Test
    void allowsFreshActiveValue() {
        assertTrue(IndicatorGate.canOpen(state(IndicatorGate.EngineState.ACTIVE,
            true, 3, 7, IndicatorGate.ValueStatus.OK, 1_000, 2_000), 2_000).allowed());
    }

    @Test
    void blocksReplayingFencedLostWarmupAndStale() {
        assertFalse(IndicatorGate.canOpen(state(IndicatorGate.EngineState.REPLAYING,
            true, 3, 7, IndicatorGate.ValueStatus.OK, 1_000, 2_000), 2_000).allowed());
        assertFalse(IndicatorGate.canOpen(state(IndicatorGate.EngineState.FENCED,
            true, 3, 7, IndicatorGate.ValueStatus.OK, 1_000, 2_000), 2_000).allowed());
        assertFalse(IndicatorGate.canOpen(state(IndicatorGate.EngineState.LOST,
            true, 3, 7, IndicatorGate.ValueStatus.OK, 1_000, 2_000), 2_000).allowed());
        assertFalse(IndicatorGate.canOpen(state(IndicatorGate.EngineState.ACTIVE,
            true, 3, 7, IndicatorGate.ValueStatus.WARMUP, 1_000, 2_000), 2_000).allowed());
        assertFalse(IndicatorGate.canOpen(state(IndicatorGate.EngineState.ACTIVE,
            true, 3, 7, IndicatorGate.ValueStatus.STALE, 1_000, 2_000), 2_000).allowed());
        assertFalse(IndicatorGate.canOpen(state(IndicatorGate.EngineState.ACTIVE,
            true, 3, 7, IndicatorGate.ValueStatus.OK, 1_000, 10_000), 10_000).allowed());
    }

    @Test
    void blocksTokenOrFencingMismatch() {
        IndicatorGate.State mismatched = new IndicatorGate.State(
            IndicatorGate.EngineState.ACTIVE, true, 4, 8,
            IndicatorGate.ValueStatus.OK, 3, 7, 1_000, 5_000);
        assertFalse(IndicatorGate.canOpen(mismatched, 2_000).allowed());
    }

    @Test
    void closeIsAlwaysAllowed() {
        assertTrue(IndicatorGate.canClose(null).allowed());
    }
}
