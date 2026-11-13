package com.quantlink.fin.aeron;

/** Venue-scoped new-order request (OrderRequestV2). */
public record OrderRequestEnvelope(
    String venueId,
    String exchange,
    String accountId,
    String bookId,
    String routeId,
    String strategyKey,
    String requestId,
    String environment,
    long clientOrderId,
    String instrumentId,
    String side,
    String offset,
    String orderType,
    String timeInForce,
    double price,
    int qty,
    long timestampNanos,
    long deploymentId,
    long deploymentGeneration,
    long orderEpoch,
    long fencingToken,
    long sourceSessionId,
    long sourcePublicationEpoch
) {
    public OrderRequestEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId is required");
        }
        if (qty <= 0) {
            throw new IllegalArgumentException("qty must be > 0");
        }
    }
}
