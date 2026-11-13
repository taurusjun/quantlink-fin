package com.quantlink.fin.aeron;

/** Venue-scoped cancel request (CancelRequestV2). */
public record CancelRequestEnvelope(
    String venueId,
    String exchange,
    String accountId,
    String routeId,
    String requestId,
    String environment,
    long clientOrderId,
    String instrumentId,
    long timestampNanos,
    long orderEpoch,
    long fencingToken,
    long sourceSessionId,
    long sourcePublicationEpoch
) {
    public CancelRequestEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId is required");
        }
        if (clientOrderId <= 0) {
            throw new IllegalArgumentException("clientOrderId must be > 0");
        }
    }
}
