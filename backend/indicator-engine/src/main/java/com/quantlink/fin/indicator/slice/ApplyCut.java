package com.quantlink.fin.indicator.slice;

/**
 * Apply point captured by the producer at a safe point. It is intentionally
 * separate from StreamCut in a periodic snapshot: applyCut is future-facing,
 * snapshot.cut is past-facing.
 */
public record ApplyCut(StreamCut cut) {
    public ApplyCut {
        if (cut == null) throw new IllegalArgumentException("cut is required");
    }
}
