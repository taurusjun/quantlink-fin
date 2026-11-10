package com.quantlink.fin.runtime.option;

import java.time.DateTimeException;
import java.time.YearMonth;

public final class OptionPricing {
    private static final double SQRT_2PI = Math.sqrt(2.0 * Math.PI);

    private OptionPricing() {
    }

    /**
     * Parse CTP/SHFE YYMM expiry (e.g. 2612 -> 2026-12). Accepts YYYYMM too
     * for callers that already carry a full year.
     */
    public static YearMonth expiryMonth(int expiry) {
        int year = expiry / 100;
        int month = expiry % 100;
        if (year < 100) {
            year += 2000;
        }
        try {
            return YearMonth.of(year, month);
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("invalid option expiry: " + expiry, ex);
        }
    }

    public static double price(double forward, double strike, double years, double rate, double vol, boolean call) {
        if (years <= 0 || vol <= 0) {
            double intrinsic = call ? Math.max(forward - strike, 0) : Math.max(strike - forward, 0);
            return Math.exp(-rate * Math.max(years, 0)) * intrinsic;
        }
        double sqrtT = Math.sqrt(years);
        double d1 = (Math.log(forward / strike) + 0.5 * vol * vol * years) / (vol * sqrtT);
        double d2 = d1 - vol * sqrtT;
        double df = Math.exp(-rate * years);
        return call
            ? df * (forward * cdf(d1) - strike * cdf(d2))
            : df * (strike * cdf(-d2) - forward * cdf(-d1));
    }

    public static Greeks greeks(double forward, double strike, double years, double rate, double vol, boolean call) {
        if (years <= 0 || vol <= 0) {
            return new Greeks(call ? (forward > strike ? 1 : 0) : (forward < strike ? -1 : 0), 0, 0, 0);
        }
        double sqrtT = Math.sqrt(years);
        double d1 = (Math.log(forward / strike) + 0.5 * vol * vol * years) / (vol * sqrtT);
        double d2 = d1 - vol * sqrtT;
        double df = Math.exp(-rate * years);
        double delta = call ? df * cdf(d1) : -df * cdf(-d1);
        double gamma = df * pdf(d1) / (forward * vol * sqrtT);
        double vega = forward * df * pdf(d1) * sqrtT;
        double theta = call
            ? -forward * df * pdf(d1) * vol / (2 * sqrtT) - rate * strike * df * cdf(d2)
            : -forward * df * pdf(d1) * vol / (2 * sqrtT) + rate * strike * df * cdf(-d2);
        return new Greeks(delta, gamma, vega, theta);
    }

    /**
     * Newton-Raphson implied vol with bisection fallback.
     */
    public static double impliedVol(double price, double forward, double strike, double years,
                                    double rate, boolean call) {
        if (price <= 0 || years <= 0) {
            return Double.NaN;
        }
        double vol = 0.2;
        for (int i = 0; i < 50; i++) {
            double diff = price(forward, strike, years, rate, vol, call) - price;
            if (Math.abs(diff) < 1e-8) {
                return vol;
            }
            double vega = greeks(forward, strike, years, rate, vol, call).vega();
            if (vega < 1e-12) {
                break;
            }
            double next = vol - diff / vega;
            if (next <= 0 || next > 5 || Double.isNaN(next)) {
                break;
            }
            vol = next;
        }
        double lo = 1e-4;
        double hi = 5.0;
        for (int i = 0; i < 100; i++) {
            double mid = 0.5 * (lo + hi);
            double diff = price(forward, strike, years, rate, mid, call) - price;
            if (Math.abs(diff) < 1e-8) {
                return mid;
            }
            if (diff > 0) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return Double.NaN;
    }

    public static double parityForward(double callPrice, double putPrice, double strike, double years, double rate) {
        return strike + (callPrice - putPrice) / Math.exp(-rate * years);
    }

    static double cdf(double x) {
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(x));
        double poly = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937
            + t * (-1.821255978 + t * 1.330274429))));
        double cdf = 1.0 - pdf(x) * poly;
        return x >= 0 ? cdf : 1.0 - cdf;
    }

    static double pdf(double x) {
        return Math.exp(-0.5 * x * x) / SQRT_2PI;
    }

    public record Greeks(double delta, double gamma, double vega, double theta) {
    }
}
