package com.quantlink.fin.aeron;

/**
 * Venue-scoped market-data envelope (MarketDataV2). Unlike the legacy
 * {@link MarketDataMessage}, this keeps the identity/session/sequence context
 * required by the venue contract.
 */
public record MarketDataEnvelope(
    String venueId,
    String exchange,
    String instrumentId,
    long sourceSessionId,
    long sourcePublicationEpoch,
    long seq,
    long eventTimeNanos,
    long publishTimeNanos,
    String environment,
    long replayEpoch,
    String replaySessionId,
    long recordingId,
    long framePosition,
    String engineId,
    boolean synthetic,
    double lastPrice,
    long volume,
    double openInterest,
    double[] bidPrices,
    int[] bidQtys,
    double[] askPrices,
    int[] askQtys
) {
    public MarketDataEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (exchange == null || exchange.isBlank()) {
            throw new IllegalArgumentException("exchange is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (sourceSessionId <= 0 || sourcePublicationEpoch <= 0 || seq <= 0) {
            throw new IllegalArgumentException("sourceSessionId/sourcePublicationEpoch/seq must be > 0");
        }
        if (environment == null || environment.isBlank()) {
            throw new IllegalArgumentException("environment is required");
        }
        bidPrices = bidPrices == null ? new double[]{0} : bidPrices.clone();
        bidQtys = bidQtys == null ? new int[]{0} : bidQtys.clone();
        askPrices = askPrices == null ? new double[]{0} : askPrices.clone();
        askQtys = askQtys == null ? new int[]{0} : askQtys.clone();
    }

    public MarketDataMessage toLegacy() {
        return new MarketDataMessage(instrumentId, eventTimeNanos, lastPrice, volume,
            openInterest, bidPrices, bidQtys, askPrices, askQtys, synthetic);
    }

    public String sequenceKey() {
        return venueId + '|' + sourceSessionId + '|' + sourcePublicationEpoch
            + '|' + exchange + '|' + instrumentId;
    }
}
