package com.quantlink.fin.aeron;

/** Venue-scoped fill event (TradeV2). */
public record TradeEnvelope(
    String venueId,
    String exchange,
    String instrumentId,
    String accountId,
    String bookId,
    String routeId,
    String strategyKey,
    String environment,
    String tradeId,
    long clientOrderId,
    String side,
    double price,
    int qty,
    double fee,
    long timestampNanos,
    String requestId,
    long deploymentId,
    long deploymentGeneration,
    long orderEpoch,
    long fencingToken,
    long sourceSessionId,
    long sourcePublicationEpoch
) {
    public TradeEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId is required");
        }
        if (tradeId == null || tradeId.isBlank()) {
            throw new IllegalArgumentException("tradeId is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (side == null || side.isBlank()) {
            throw new IllegalArgumentException("side is required");
        }
        if (qty <= 0) {
            throw new IllegalArgumentException("qty must be > 0");
        }
    }
}
