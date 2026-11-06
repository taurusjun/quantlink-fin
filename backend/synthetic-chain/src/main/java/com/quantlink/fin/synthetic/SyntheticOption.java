package com.quantlink.fin.synthetic;

import java.time.YearMonth;

public record SyntheticOption(
    String underlyingId,
    String instrumentId,
    YearMonth expiry,
    double strike,
    char callPut,
    double iv,
    double theo,
    double bid,
    double ask,
    double delta,
    double vega,
    double multiplier,
    double tickSize,
    int lotSize,
    boolean synthetic
) {
    public boolean isCall() {
        return callPut == 'C';
    }
}
