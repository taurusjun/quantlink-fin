package com.quantlink.fin.runner.volrev;

/**
 * Black-76 implied volatility exactly as the research strategy solves it
 * ({@code backtest/phase1.py iv_scalar} / {@code iv_vec}): Newton from 0.30, twelve
 * steps, sigma clamped to [0.001, 5], and NaN when the price residual stays above
 * 1e-4 of the price. Deep in- or out-of-the-money strikes, where vega vanishes,
 * fail that check and so never signal — the research relies on it, so the
 * strategy must not use a solver that converges where this one gives up.
 */
final class ResearchIv {
    private static final int ITERATIONS = 12;
    private static final double START = 0.30;
    private static final double MIN_SIGMA = 1e-3;
    private static final double MAX_SIGMA = 5.0;
    private static final double MAX_RESIDUAL = 1e-4;
    private static final double SQRT2 = Math.sqrt(2.0);
    private static final double SQRT_2PI = Math.sqrt(2.0 * Math.PI);

    private ResearchIv() {
    }

    /** Zero rate, as the research and the C++ quoting use. */
    static double solve(double price, double forward, double strike, double tau, boolean call) {
        if (!(price > 0 && forward > 0 && strike > 0 && tau > 0)) return Double.NaN;
        double intrinsic = call ? Math.max(forward - strike, 0) : Math.max(strike - forward, 0);
        if (price < intrinsic - 1e-9) return Double.NaN;
        double logFk = Math.log(forward / strike);
        double sqrtT = Math.sqrt(Math.max(tau, 1e-12));
        double sigma = START;
        for (int i = 0; i < ITERATIONS; i++) {
            double[] pv = priceVega(logFk, forward, strike, tau, sqrtT, sigma, call);
            double step = pv[1] > 1e-10 ? (pv[0] - price) / pv[1] : 0.0;
            sigma = Math.min(MAX_SIGMA, Math.max(MIN_SIGMA, sigma - step));
        }
        if (!Double.isFinite(sigma)) return Double.NaN;
        double residual = Math.abs(priceVega(logFk, forward, strike, tau, sqrtT, sigma, call)[0] - price)
            / Math.max(price, 1e-9);
        return residual > MAX_RESIDUAL ? Double.NaN : sigma;
    }

    private static double[] priceVega(double logFk, double forward, double strike, double tau, double sqrtT,
                                      double sigma, boolean call) {
        double d1 = (logFk + 0.5 * sigma * sigma * tau) / (sigma * sqrtT);
        double d2 = d1 - sigma * sqrtT;
        double price = call ? forward * cdf(d1) - strike * cdf(d2) : strike * cdf(-d2) - forward * cdf(-d1);
        double vega = forward * Math.exp(-0.5 * d1 * d1) / SQRT_2PI * sqrtT;
        return new double[] {price, vega};
    }

    /** Normal CDF through erfc, accurate in the left tail (no 1 - (1 - x) cancellation). */
    static double cdf(double x) {
        return 0.5 * erfc(-x / SQRT2);
    }

    /** Complementary error function, fractional error below 1.2e-7 (Numerical Recipes erfcc). */
    static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1.0 / (1.0 + 0.5 * z);
        double ans = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
            + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
            + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? ans : 2.0 - ans;
    }
}
