package com.quantlink.fin.synthetic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

public final class SyntheticChainGenerator {
    private SyntheticChainGenerator() {
    }

    public static List<SyntheticOption> generate(
        SyntheticChainConfig config,
        double forward,
        LocalDate valuationDate
    ) {
        if (forward <= 0) {
            throw new IllegalArgumentException("forward must be positive");
        }
        List<SyntheticOption> result = new ArrayList<>(config.expiries().size() * config.strikeCount() * 2);
        double center = Math.round(forward / config.strikeStep()) * config.strikeStep();
        double start = center - (config.strikeCount() / 2.0) * config.strikeStep();

        for (YearMonth expiry : config.expiries()) {
            double years = yearsToExpiry(valuationDate, expiry);
            for (int i = 0; i < config.strikeCount(); i++) {
                double strike = start + i * config.strikeStep();
                if (strike <= 0) {
                    continue;
                }
                double iv = iv(config, forward, strike, years);
                result.add(option(config, forward, strike, expiry, years, iv, true));
                result.add(option(config, forward, strike, expiry, years, iv, false));
            }
        }
        return result;
    }

    static double yearsToExpiry(LocalDate valuationDate, YearMonth expiry) {
        LocalDate end = expiry.atEndOfMonth();
        long days = ChronoUnit.DAYS.between(valuationDate, end);
        return Math.max(days, 1) / 365.0;
    }

    static double iv(SyntheticChainConfig config, double forward, double strike, double years) {
        double moneyness = strike / forward - 1.0;
        double value = config.baseIv() + config.skew() * moneyness + config.termStructure() * years;
        return Math.max(0.01, Math.min(value, 5.0));
    }

    private static SyntheticOption option(
        SyntheticChainConfig config,
        double forward,
        double strike,
        YearMonth expiry,
        double years,
        double iv,
        boolean call
    ) {
        double theo = BlackScholes.price(forward, strike, years, config.rate(), iv, call);
        double halfSpread = config.spreadTicks() * config.tickSize() / 2.0;
        double bid = Math.max(config.tickSize(), theo - halfSpread);
        double ask = theo + halfSpread;
        double delta = BlackScholes.delta(forward, strike, years, config.rate(), iv, call);
        double vega = BlackScholes.vega(forward, strike, years, config.rate(), iv);
        char callPut = call ? 'C' : 'P';
        String instrumentId = config.underlying() + callPut + formatStrike(strike);
        return new SyntheticOption(
            config.underlying(),
            instrumentId,
            expiry,
            strike,
            callPut,
            iv,
            theo,
            bid,
            ask,
            delta,
            vega,
            config.multiplier(),
            config.tickSize(),
            config.lotSize(),
            true
        );
    }

    static String formatStrike(double strike) {
        return BigDecimal.valueOf(strike).stripTrailingZeros().toPlainString();
    }
}
