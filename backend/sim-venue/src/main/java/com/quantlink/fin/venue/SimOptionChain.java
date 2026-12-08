package com.quantlink.fin.venue;

import com.quantlink.fin.runtime.carry.CarryCurveModel;
import com.quantlink.fin.runtime.option.OptionPricing;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Option chain quoted by the simulated venue.
 *
 * <p>Every contract is priced off its underlying future on each tick with one
 * volatility model, so implied vols recovered from the quotes form a smile the
 * carry runner can fit. To make buy and sell candidates appear, one cheap and
 * one rich contract per chain rotate on a fixed schedule.</p>
 *
 * <p>Instrument ids follow the convention of the instruments table:
 * {@code underlying + C/P + strike}, e.g. {@code ag2702C14000}.</p>
 */
final class SimOptionChain {
    /** Half spread in ticks on each side of the theoretical value. */
    static final int HALF_SPREAD_TICKS = 2;
    /** The mispriced pair of contracts changes on this period. */
    static final long DISLOCATION_PERIOD_MS = 20_000;
    static final double DISLOCATION_VOL = 0.025;
    static final double RATE = 0.02;

    record Spec(String underlyingId, int expiry, double baseIv, double skew, double curvature,
                double strikeStep, int strikeCount, double tickSize, String exchange) {
        /**
         * {@code underlying:expiry:baseIv:skew:curvature:strikeStep:strikeCount:tickSize[:exchange]}
         */
        static Spec parse(String text) {
            String[] parts = text == null ? new String[0] : text.split(":");
            if (parts.length < 8 || parts.length > 9) {
                throw new IllegalArgumentException("--md-option-chain expects "
                    + "underlying:expiry:baseIv:skew:curvature:strikeStep:strikeCount:tickSize"
                    + "[:exchange]");
            }
            try {
                Spec spec = new Spec(parts[0], Integer.parseInt(parts[1]),
                    Double.parseDouble(parts[2]), Double.parseDouble(parts[3]),
                    Double.parseDouble(parts[4]), Double.parseDouble(parts[5]),
                    Integer.parseInt(parts[6]), Double.parseDouble(parts[7]),
                    parts.length == 9 ? parts[8] : "SHFE");
                spec.validate();
                return spec;
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("bad --md-option-chain value: " + text, ex);
            }
        }

        private void validate() {
            if (underlyingId.isBlank() || baseIv <= 0 || strikeStep <= 0 || strikeCount <= 0
                || tickSize <= 0) {
                throw new IllegalArgumentException(
                    "option chain needs underlying, positive baseIv/strikeStep/strikeCount/tickSize");
            }
            // Rejects an expiry that is not a valid YYMM.
            CarryCurveModel.estimatedExpiryDate(expiry);
        }

        /** Fixes the strike grid around the underlying's base price: a call and a put per strike. */
        SimOptionChain centered(double basePrice) {
            if (!(basePrice > 0)) {
                throw new IllegalArgumentException(
                    "option chain needs a positive base price for " + underlyingId);
            }
            double center = Math.round(basePrice / strikeStep) * strikeStep;
            double start = center - (strikeCount - 1) / 2.0 * strikeStep;
            Leg[] legs = new Leg[strikeCount * 2];
            for (int i = 0; i < strikeCount; i++) {
                double strike = Math.round((start + i * strikeStep) / strikeStep) * strikeStep;
                if (strike <= 0) {
                    throw new IllegalArgumentException(
                        "strike grid leaves a non-positive strike for " + underlyingId);
                }
                legs[2 * i] = new Leg(underlyingId + CarryCurveModel.code(true, strike), true, strike);
                legs[2 * i + 1] = new Leg(underlyingId + CarryCurveModel.code(false, strike),
                    false, strike);
            }
            return new SimOptionChain(underlyingId, expiry, baseIv, skew, curvature, tickSize,
                exchange, legs);
        }
    }

    record Leg(String instrumentId, boolean call, double strike) {
    }

    record Quote(double bid, double ask) {
    }

    private final String underlyingId;
    private final int expiry;
    private final double baseIv;
    private final double skew;
    private final double curvature;
    private final double tickSize;
    private final String exchange;
    private final Leg[] legs;

    private SimOptionChain(String underlyingId, int expiry, double baseIv, double skew,
                           double curvature, double tickSize, String exchange, Leg[] legs) {
        this.underlyingId = underlyingId;
        this.expiry = expiry;
        this.baseIv = baseIv;
        this.skew = skew;
        this.curvature = curvature;
        this.tickSize = tickSize;
        this.exchange = exchange;
        this.legs = legs;
    }

    String underlyingId() {
        return underlyingId;
    }

    String exchange() {
        return exchange;
    }

    double tickSize() {
        return tickSize;
    }

    Leg[] legs() {
        return legs;
    }

    /** Years to the estimated expiry date; zero once the chain has expired. */
    double years(LocalDate today) {
        LocalDate expiryDate = LocalDate.parse(CarryCurveModel.estimatedExpiryDate(expiry));
        return Math.max(0, ChronoUnit.DAYS.between(today, expiryDate)) / 365.0;
    }

    /** Index of the deliberately cheap contract of the current period; the rich one is half a chain away. */
    static int dislocated(int legCount, long nowMillis) {
        int period = (int) Math.floorDiv(nowMillis, DISLOCATION_PERIOD_MS);
        return Math.floorMod(period * 3, legCount);
    }

    double vol(int leg, double forward, long nowMillis) {
        double k = Math.log(legs[leg].strike() / forward);
        double vol = baseIv + skew * k + curvature * k * k;
        int cheap = dislocated(legs.length, nowMillis);
        if (leg == cheap) vol -= DISLOCATION_VOL;
        if (leg == (cheap + legs.length / 2) % legs.length) vol += DISLOCATION_VOL;
        return Math.max(0.03, Math.min(vol, 3.0));
    }

    Quote quote(int leg, double forward, double years, long nowMillis) {
        Leg option = legs[leg];
        double theo = OptionPricing.price(forward, option.strike(), years, RATE,
            vol(leg, forward, nowMillis), option.call());
        double half = HALF_SPREAD_TICKS * tickSize;
        double bid = Math.max(tickSize, round(theo - half));
        double ask = Math.max(bid + tickSize, round(theo + half));
        return new Quote(bid, ask);
    }

    private double round(double price) {
        return Math.round(price / tickSize) * tickSize;
    }
}
