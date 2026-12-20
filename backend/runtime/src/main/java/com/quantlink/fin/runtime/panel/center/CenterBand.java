package com.quantlink.fin.runtime.panel.center;

/**
 * Evaluates the centre and its band at a strike, {@code quoting/d_center.py::DCenter}.
 *
 * <pre>
 *   theta_c(K) = max(z * sqrt((s_lag(x) fac)^2 + (s_loo(x) fac)^2), FLOOR_IV, tick IV)
 *   tradable band = centre +- (theta_c + SPREAD_MULT * half spread)
 *   x = ln(K/F)/sqrt(tau),  fac = sqrt(TAU_REF/tau)
 * </pre>
 *
 * <p>The tick floor is the vol one option tick moves the Black-76 price by,
 * {@code tick / vega}: a band narrower than that cannot be told apart from
 * the tick grid. The tick is the option's own minimum price change from the
 * instrument master; the research's fixed {@code OPT_TICK = 0.5} is right for
 * silver but one tick of gold options is 0.02 and of copper 2.</p>
 */
public final class CenterBand {
    /** Floor of theta_c, vol. */
    public static final double FLOOR_IV = 2e-4;
    /** Multiple of the half spread the tradable band adds to theta_c ({@code run_d_bt_all --spread-mult}). */
    public static final double SPREAD_MULT = 1.5;

    private CenterBand() {
    }

    /** True when {@code ln(K/F)} lies on the centre's grid, the only range the centre is defined on. */
    public static boolean inRange(double logMoneyness) {
        double[] grid = SurfaceCenter.KGRID;
        return logMoneyness >= grid[0] && logMoneyness <= grid[grid.length - 1];
    }

    /** The centre's vol at {@code ln(K/F)}. */
    public static double centerAt(double[] center, double logMoneyness) {
        return CenterMath.interp(logMoneyness, SurfaceCenter.KGRID, center);
    }

    /**
     * theta_c at {@code ln(K/F)}, tick floor included, half spread not.
     *
     * @param centerIv the centre at this contract, {@link SurfaceCenter.View#centerAt} (the tick floor is in its vol)
     *
     * @param optionTick the options' minimum price change, in premium
     */
    public static double thetaC(double centerIv, BandProfile profile, double forward,
                                double tau, double optionTick, double logMoneyness) {
        double safeTau = Math.max(tau, 1e-12);
        double x = logMoneyness / Math.sqrt(safeTau);
        int bucket = bucket(x);
        double fac = Math.sqrt(BandCalibration.TAU_REF / safeTau);
        double lag = profile.sLag()[bucket] * fac;
        double loo = profile.sLoo()[bucket] * fac;
        double theta = profile.z() * Math.sqrt(lag * lag + loo * loo);
        double tick = tickIv(forward, forward * Math.exp(logMoneyness), tau, centerIv, optionTick);
        double floor = Math.max(FLOOR_IV, Double.isFinite(tick) ? tick : FLOOR_IV);
        return Math.max(theta, floor);
    }

    /** {@code black76_tick_iv}: one tick of premium in vol, infinite where vega vanishes. */
    static double tickIv(double forward, double strike, double tau, double iv, double optionTick) {
        double sigma = Math.max(iv, 1e-6);
        double t = Math.max(tau, 1e-9);
        double sq = sigma * Math.sqrt(t);
        double d1 = (Math.log(forward / strike) + 0.5 * sigma * sigma * t) / sq;
        double phi = Math.exp(-0.5 * d1 * d1) / Math.sqrt(2.0 * Math.PI);
        double vega = forward * Math.sqrt(t) * phi;
        return vega > 1e-12 ? optionTick / vega : Double.POSITIVE_INFINITY;
    }

    /** {@code searchsorted(XEDGES, x, 'right') - 1}, clipped to the buckets. */
    static int bucket(double x) {
        double[] edges = BandCalibration.XEDGES;
        int count = 0;
        for (double edge : edges) {
            if (edge <= x) count++;
        }
        int bucket = count - 1;
        return Math.max(0, Math.min(BandCalibration.NBK - 1, bucket));
    }
}
