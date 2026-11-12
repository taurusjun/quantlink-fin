package com.quantlink.fin.indicator.slice;

/** State seam for 1m and 1d indicators. */
public interface IndicatorState {
    void onEvent(MarketEvent event);

    boolean initialized();

    int samples();

    double value();

    long lastSeq();

    int lastSessionId();

    String stateType();

    String snapshotJson();
}
