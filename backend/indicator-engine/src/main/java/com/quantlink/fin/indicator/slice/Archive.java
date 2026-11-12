package com.quantlink.fin.indicator.slice;

/** Archive seam; production implementation wraps Aeron Archive replay. */
public interface Archive {
    void replay(long recordingId, long fromPosition, long toPositionExclusive,
                java.util.function.Consumer<MarketEvent> consumer);

    default long firstPosition(long recordingId) {
        return 0;
    }

    StreamCut lastCut();
}
