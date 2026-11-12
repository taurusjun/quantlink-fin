package com.quantlink.fin.indicator.slice;

/** No-op archive for live-only runtime; liveCut is seeded at 0. */
public final class NoopArchive implements Archive {
    private final int streamId;

    public NoopArchive(int streamId) {
        this.streamId = streamId;
    }

    @Override
    public void replay(long recordingId, long fromPosition, long toPositionExclusive,
                       java.util.function.Consumer<MarketEvent> consumer) {
    }

    @Override
    public StreamCut lastCut() {
        return new StreamCut(0, streamId, 0, 0, 0, 0);
    }
}
