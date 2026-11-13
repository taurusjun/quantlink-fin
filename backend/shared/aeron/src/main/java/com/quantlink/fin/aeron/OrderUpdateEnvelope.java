package com.quantlink.fin.aeron;

/** Venue-scoped order-update event (OrderUpdateV2). */
public record OrderUpdateEnvelope(
    String venueId,
    String exchange,
    String accountId,
    String bookId,
    String routeId,
    String strategyKey,
    String environment,
    long clientOrderId,
    String exchangeOrderId,
    String status,
    int filledQty,
    int remainingQty,
    double avgPrice,
    String reason,
    long timestampNanos,
    long eventTimeNanos,
    String requestId,
    long sequence,
    long deploymentId,
    long deploymentGeneration,
    long orderEpoch,
    long fencingToken,
    long sourceSessionId,
    long sourcePublicationEpoch
) {
    public OrderUpdateEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId is required");
        }
        if (clientOrderId <= 0) {
            throw new IllegalArgumentException("clientOrderId must be > 0");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("status is required");
        }
    }
}
