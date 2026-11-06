package com.quantlink.fin.synthetic;

/**
 * Black-Scholes for options on futures. Kept deterministic and dependency-free.
 */
public final class BlackScholes {
    private static final double SQRT_2PI = Math.sqrt(2.0 * Math.PI);

    private BlackScholes() {
    }

    public static double price(double forward, double strike, double years, double rate, double vol, boolean call) {
        if (years <= 0.0 || vol <= 0.0) {
            double intrinsic = call ? Math.max(forward - strike, 0.0) : Math.max(strike - forward, 0.0);
            return Math.exp(-rate * Math.max(years, 0.0)) * intrinsic;
        }
        double sqrtT = Math.sqrt(years);
        double d1 = (Math.log(forward / strike) + 0.5 * vol * vol * years) / (vol * sqrtT);
        double d2 = d1 - vol * sqrtT;
        double df = Math.exp(-rate * years);
        if (call) {
            return df * (forward * cdf(d1) - strike * cdf(d2));
        }
        return df * (strike * cdf(-d2) - forward * cdf(-d1));
    }

    public static double delta(double forward, double strike, double years, double rate, double vol, boolean call) {
        if (years <= 0.0 || vol <= 0.0) {
            if (call) {
                return forward > strike ? 1.0 : 0.0;
            }
            return forward < strike ? -1.0 : 0.0;
        }
        double sqrtT = Math.sqrt(years);
        double d1 = (Math.log(forward / strike) + 0.5 * vol * vol * years) / (vol * sqrtT);
        double df = Math.exp(-rate * years);
        return call ? df * cdf(d1) : -df * cdf(-d1);
    }

    public static double vega(double forward, double strike, double years, double rate, double vol) {
        if (years <= 0.0 || vol <= 0.0) {
            return 0.0;
        }
        double sqrtT = Math.sqrt(years);
        double d1 = (Math.log(forward / strike) + 0.5 * vol * vol * years) / (vol * sqrtT);
        return forward * Math.exp(-rate * years) * pdf(d1) * sqrtT;
    }

    public static double cdf(double x) {
        // Abramowitz and Stegun 7.1.26
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(x));
        double poly = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937
            + t * (-1.821255978 + t * 1.330274429))));
        double cdf = 1.0 - pdf(x) * poly;
        return x >= 0 ? cdf : 1.0 - cdf;
    }

    public static double pdf(double x) {
        return Math.exp(-0.5 * x * x) / SQRT_2PI;
    }
}
