package com.quantlink.fin.indicator.slice;

import java.util.Objects;

public record IndicatorSpec(
    String indicatorId,
    String counterpartyId,
    String exchange,
    String instrumentId,
    String timeframe,
    int period
) {
    public IndicatorSpec {
        Objects.requireNonNull(indicatorId, "indicatorId");
        Objects.requireNonNull(counterpartyId, "counterpartyId");
        Objects.requireNonNull(exchange, "exchange");
        Objects.requireNonNull(instrumentId, "instrumentId");
        if (!"1m".equals(timeframe)) throw new IllegalArgumentException("vertical slice supports 1m only");
        if (period < 1) throw new IllegalArgumentException("period must be > 0");
    }

    public String inputKey() {
        return counterpartyId + "/" + exchange + "/" + instrumentId;
    }
}
