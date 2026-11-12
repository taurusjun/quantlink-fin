package com.quantlink.fin.indicator.slice;

import java.util.Map;

public final class EngineSnapshot {
    public record IndicatorSnapshot(
        String indicatorId,
        long watermark,
        String stateType,
        String stateJson
    ) {
    }

    public record Snapshot(
        Map<String, IndicatorSnapshot> indicators,
        StreamCut cut,
        long capturedAtMillis
    ) {
        public Snapshot {
            indicators = Map.copyOf(indicators);
        }
    }
}
