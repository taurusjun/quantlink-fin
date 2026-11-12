package com.quantlink.fin.indicator.slice;

/**
 * Apply point captured by the producer at a safe point. applyId is persisted
 * before replay so a crash can resume the same apply operation.
 */
public record ApplyCut(
    String applyId,
    String indicatorId,
    StreamCut cut,
    long capturedAtMillis
) {
    public ApplyCut {
        if (applyId == null || applyId.isBlank()) throw new IllegalArgumentException("applyId is required");
        if (indicatorId == null || indicatorId.isBlank()) throw new IllegalArgumentException("indicatorId is required");
        if (cut == null) throw new IllegalArgumentException("cut is required");
    }
}
