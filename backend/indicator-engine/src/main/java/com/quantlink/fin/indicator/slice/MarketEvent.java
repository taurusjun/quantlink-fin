package com.quantlink.fin.indicator.slice;

import java.util.Objects;

/**
 * A 1-minute bar event in the vertical slice. Position/length model an Aeron
 * stream fragment; nextPosition is exclusive.
 */
public record MarketEvent(
    String counterpartyId,
    String exchange,
    String instrumentId,
    int sessionId,
    long seq,
    long position,
    int fragmentLength,
    long eventTimeMillis,
    double close
) {
    public MarketEvent {
        Objects.requireNonNull(counterpartyId, "counterpartyId");
        Objects.requireNonNull(exchange, "exchange");
        Objects.requireNonNull(instrumentId, "instrumentId");
        if (seq < 1) throw new IllegalArgumentException("seq must start at 1");
        if (position < 0) throw new IllegalArgumentException("position must be >= 0");
        if (fragmentLength <= 0) throw new IllegalArgumentException("fragmentLength must be > 0");
        if (!Double.isFinite(close) || close <= 0) throw new IllegalArgumentException("close must be finite and > 0");
    }

    public long nextPosition() {
        return position + fragmentLength;
    }

    public String inputKey() {
        return counterpartyId + "/" + exchange + "/" + instrumentId;
    }
}
