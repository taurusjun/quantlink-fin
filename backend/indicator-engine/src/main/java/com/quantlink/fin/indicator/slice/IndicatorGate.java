package com.quantlink.fin.indicator.slice;

/** Pure pre-trade gate for indicator-driven strategies. */
public final class IndicatorGate {
    public enum EngineState { ACTIVE, REPLAYING, FENCED, LOST, STOPPED }
    public enum ValueStatus { OK, WARMUP, STALE, NO_DATA, PRODUCER_LOST, STOPPED }

    public record State(
        EngineState engineState,
        boolean leaseActive,
        long leaseTokenEpoch,
        long leaseFencingToken,
        ValueStatus valueStatus,
        long valueTokenEpoch,
        long valueFencingToken,
        long valueAsOfMillis,
        long maxAgeMillis
    ) {
    }

    public record Decision(boolean allowed, String reason) {
    }

    private IndicatorGate() {
    }

    public static Decision canOpen(State state, long nowMillis) {
        if (state == null) return new Decision(false, "NO_INDICATOR_STATE");
        if (state.engineState() != EngineState.ACTIVE) {
            return new Decision(false, "ENGINE_" + state.engineState());
        }
        if (!state.leaseActive()) return new Decision(false, "LEASE_INACTIVE");
        if (state.leaseTokenEpoch() != state.valueTokenEpoch()
            || state.leaseFencingToken() != state.valueFencingToken()) {
            return new Decision(false, "FENCED_VALUE");
        }
        if (state.valueStatus() != ValueStatus.OK) {
            return new Decision(false, "VALUE_" + state.valueStatus());
        }
        if (state.valueAsOfMillis() <= 0
            || nowMillis - state.valueAsOfMillis() > state.maxAgeMillis()) {
            return new Decision(false, "VALUE_STALE");
        }
        return new Decision(true, "OK");
    }

    /** Closing must remain possible even when the producer/gate is down. */
    public static Decision canClose(State ignored) {
        return new Decision(true, "CLOSE_ALWAYS_ALLOWED");
    }
}
