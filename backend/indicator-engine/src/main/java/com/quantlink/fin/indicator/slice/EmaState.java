package com.quantlink.fin.indicator.slice;

import java.util.Objects;

/** Minimal stateful EMA state; one instance per indicator key. */
public final class EmaState {
    public record Snapshot(
        int period,
        int samples,
        double ema,
        boolean initialized,
        int lastSessionId,
        long lastSeq
    ) {
    }

    private final int period;
    private int samples;
    private double ema;
    private boolean initialized;
    private int lastSessionId = -1;
    private long lastSeq = -1;

    public EmaState(int period) {
        if (period < 1) throw new IllegalArgumentException("period must be > 0");
        this.period = period;
    }

    public void onEvent(MarketEvent event) {
        Objects.requireNonNull(event, "event");
        if (event.sessionId() == lastSessionId && event.seq() <= lastSeq) {
            return; // duplicate/out-of-order within same session
        }
        if (!initialized) {
            ema = event.close();
            initialized = true;
        } else {
            double alpha = 2.0 / (period + 1);
            ema = alpha * event.close() + (1 - alpha) * ema;
        }
        samples++;
        lastSessionId = event.sessionId();
        lastSeq = event.seq();
    }

    public boolean initialized() {
        return initialized;
    }

    public int samples() {
        return samples;
    }

    public double value() {
        return ema;
    }

    public long lastSeq() {
        return lastSeq;
    }

    public int lastSessionId() {
        return lastSessionId;
    }

    public Snapshot snapshot() {
        return new Snapshot(period, samples, ema, initialized, lastSessionId, lastSeq);
    }

    public static EmaState restore(Snapshot snapshot) {
        EmaState state = new EmaState(snapshot.period());
        state.samples = snapshot.samples();
        state.ema = snapshot.ema();
        state.initialized = snapshot.initialized();
        state.lastSessionId = snapshot.lastSessionId();
        state.lastSeq = snapshot.lastSeq();
        return state;
    }
}
