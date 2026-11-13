package com.quantlink.fin.aeron;

import java.util.Map;

/** Venue session/lease/fencing event (VenueSession). */
public record VenueSessionEnvelope(
    String venueId,
    String accountId,
    String orsId,
    long sourceSessionId,
    long sourcePublicationEpoch,
    long fencingToken,
    String tradingDay,
    String loginState,
    String settlementState,
    long leaseExpiryMillis,
    String adapterSessionId,
    String state,
    String reason,
    long timestampNanos,
    Map<Integer, Long> lastSeqByStream
) {
    public VenueSessionEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId is required");
        }
        if (orsId == null || orsId.isBlank()) {
            throw new IllegalArgumentException("orsId is required");
        }
        if (sourceSessionId <= 0 || sourcePublicationEpoch <= 0) {
            throw new IllegalArgumentException("session/epoch must be > 0");
        }
        if (state == null || state.isBlank()) {
            throw new IllegalArgumentException("state is required");
        }
        lastSeqByStream = lastSeqByStream == null ? Map.of() : Map.copyOf(lastSeqByStream);
    }
}
