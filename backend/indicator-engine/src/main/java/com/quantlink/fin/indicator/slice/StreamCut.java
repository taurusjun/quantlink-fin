package com.quantlink.fin.indicator.slice;

/**
 * Logical stream position used by the slice. In production this must be
 * mapped to Aeron byte position + fragment length; the slice deliberately
 * keeps position/length explicit so position+1 is never assumed.
 */
public record StreamCut(
    long recordingId,
    int streamId,
    int sessionId,
    long position,
    long nextPosition,
    long eventTimeMillis
) {
    public StreamCut {
        if (position < 0) throw new IllegalArgumentException("position must be >= 0");
        if (nextPosition < position) throw new IllegalArgumentException("nextPosition must be >= position");
    }
}
