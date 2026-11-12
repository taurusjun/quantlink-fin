package com.quantlink.fin.indicator.slice;

public record Lease(
    String engineId,
    long tokenEpoch,
    long fencingToken,
    long expiresAtMillis
) {
}
