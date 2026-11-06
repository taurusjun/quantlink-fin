package com.quantlink.fin.synthetic;

import java.time.YearMonth;
import java.util.List;

public record SyntheticChainConfig(
    String underlying,
    List<YearMonth> expiries,
    double strikeStep,
    int strikeCount,
    double multiplier,
    double tickSize,
    int lotSize,
    double baseIv,
    double skew,
    double termStructure,
    double rate,
    int spreadTicks
) {
    public SyntheticChainConfig {
        if (underlying == null || underlying.isBlank()) {
            throw new IllegalArgumentException("underlying is required");
        }
        if (expiries == null || expiries.isEmpty()) {
            throw new IllegalArgumentException("at least one expiry is required");
        }
        if (strikeStep <= 0 || strikeCount <= 0) {
            throw new IllegalArgumentException("strikeStep/strikeCount must be positive");
        }
        if (tickSize <= 0 || multiplier <= 0 || lotSize <= 0) {
            throw new IllegalArgumentException("tickSize/multiplier/lotSize must be positive");
        }
        expiries = List.copyOf(expiries);
    }
}
