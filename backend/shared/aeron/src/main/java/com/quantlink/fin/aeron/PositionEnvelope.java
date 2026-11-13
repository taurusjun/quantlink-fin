package com.quantlink.fin.aeron;

/** Venue-scoped position snapshot (PositionSnapshotV2). */
public record PositionEnvelope(
    String venueId,
    String exchange,
    String accountId,
    String instrumentId,
    long longQty,
    long shortQty,
    long todayLong,
    long todayShort,
    long yesterdayLong,
    long yesterdayShort,
    double avgPrice,
    double longAvgPrice,
    double shortAvgPrice,
    double settlementPrice,
    long timestampNanos,
    long deploymentId,
    long deploymentGeneration,
    long orderEpoch,
    long fencingToken,
    String environment,
    String snapshotId,
    String source
) {
    public PositionEnvelope {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (environment == null || environment.isBlank()) {
            throw new IllegalArgumentException("environment is required");
        }
    }

    public long netQty() {
        return longQty - shortQty;
    }
}
