package com.quantlink.fin.runtime.panel.center;

import java.util.Arrays;
import java.util.List;

/**
 * The band's rolling calibration, {@code d_build.calibrate_rolling} (m17).
 *
 * <pre>
 *   theta_c(k) = z * sqrt((s_lag(x) fac)^2 + (s_loo(x) fac)^2),  x = ln(K/F)/sqrt(tau)
 * </pre>
 *
 * <ul>
 *   <li>{@code s_lag}: robust sigma of {@code D = instant - centre}, how far the
 *       centre lags the single-frame curve;</li>
 *   <li>{@code s_loo}: robust sigma of the residual fit's leave-one-out error,
 *       how far one quote's vol is from what its neighbours imply;</li>
 *   <li>both per bucket of {@code x} (12 buckets, own estimate only with at
 *       least {@link #MIN_BK} points, else the window-wide value), floored by
 *       the product's IV-change prior, in the reference-tau space
 *       ({@code * sqrt(tau/tau_ref)});</li>
 *   <li>{@code z}: the 90 % quantile of {@code |M| / base}, {@code M = mid -
 *       centre}, clipped to [1.645, 8], so the band covers 90 % of the market
 *       mids' deviation from the centre. Since m17 the numerator is the mid's
 *       deviation, not the instant curve's: the trading signal compares the
 *       market with the centre.</li>
 * </ul>
 */
public final class BandCalibration {
    /** Edges of the {@code x = ln(K/F)/sqrt(tau)} buckets. */
    public static final double[] XEDGES = {-1.20, -0.90, -0.65, -0.45, -0.28, -0.14, 0.0,
        0.14, 0.28, 0.45, 0.65, 0.90, 1.20};
    public static final double[] XCNTR = centres();
    public static final int NBK = XCNTR.length;
    /** The horizon the sigmas are expressed at, years. */
    public static final double TAU_REF = 0.082;
    static final int MIN_BK = 20;
    static final double Z_TARGET = 0.90;
    static final double Z_MIN = 1.645;
    static final double Z_MAX = 8.0;
    static final double LOO_FLOOR = 2e-4;
    static final double LAG_FLOOR = 2e-4;
    static final double LAG_COEF = 0.25;
    static final double LOO_COEF = 0.03;

    private BandCalibration() {
    }

    /** {@code floor_lag = max(2e-4, 0.25 sigma_iv)}, in the reference-tau space. */
    public static double floorLag(double sigmaIv) {
        return Math.max(LAG_FLOOR, LAG_COEF * sigmaIv);
    }

    /** {@code floor_loo = max(2e-4, 0.03 sigma_iv)}, in the reference-tau space. */
    public static double floorLoo(double sigmaIv) {
        return Math.max(LOO_FLOOR, LOO_COEF * sigmaIv);
    }

    /** Calibrates from the window's records; an empty window gives the floors and z = 1.645. */
    public static BandProfile calibrate(List<CenterRecord> window, double floorLoo, double floorLag) {
        if (window.isEmpty()) {
            double[] loo = new double[NBK];
            double[] lag = new double[NBK];
            Arrays.fill(loo, floorLoo);
            Arrays.fill(lag, floorLag);
            return new BandProfile(Z_MIN, lag, loo);
        }
        int total = 0;
        for (CenterRecord record : window) total += record.x().length;
        double[] x = new double[total];
        double[] d = new double[total];
        double[] l = new double[total];
        double[] m = new double[total];
        int at = 0;
        for (CenterRecord record : window) {
            double fac = Math.sqrt(record.tau() / TAU_REF);
            for (int i = 0; i < record.x().length; i++) {
                x[at] = record.x()[i];
                d[at] = record.d()[i] * fac;
                l[at] = record.loo()[i] * fac;
                m[at] = record.m()[i] * fac;
                at++;
            }
        }
        double globalLoo = CenterMath.pyMax(CenterMath.robustSigma(l, total), floorLoo);
        double globalLag = CenterMath.pyMax(CenterMath.robustSigma(d, total), floorLag);
        double[] sLoo = new double[NBK];
        double[] sLag = new double[NBK];
        Arrays.fill(sLoo, globalLoo);
        Arrays.fill(sLag, globalLag);
        double[] bucketL = new double[total];
        double[] bucketD = new double[total];
        for (int b = 0; b < NBK; b++) {
            double lo = XEDGES[b];
            double hi = XEDGES[b + 1];
            int n = 0;
            for (int i = 0; i < total; i++) {
                boolean in = b < NBK - 1 ? x[i] >= lo && x[i] < hi : x[i] >= lo && x[i] <= hi;
                if (!in) continue;
                bucketL[n] = l[i];
                bucketD[n] = d[i];
                n++;
            }
            if (n >= MIN_BK) {
                sLoo[b] = CenterMath.pyMax(CenterMath.robustSigma(bucketL, n), floorLoo);
                sLag[b] = CenterMath.pyMax(CenterMath.robustSigma(bucketD, n), floorLag);
            }
        }
        double[] ratio = new double[total];
        int finite = 0;
        for (int i = 0; i < total; i++) {
            double baseLoo = CenterMath.interp(x[i], XCNTR, sLoo);
            double baseLag = CenterMath.interp(x[i], XCNTR, sLag);
            double base = Math.sqrt(baseLoo * baseLoo + baseLag * baseLag);
            double value = Math.abs(m[i]) / (Double.isNaN(base) ? Double.NaN : Math.max(base, 1e-9));
            if (Double.isFinite(value)) ratio[finite++] = value;
        }
        double z = finite == 0 ? Z_MIN
            : Math.max(Z_MIN, Math.min(Z_MAX, CenterMath.quantile(ratio, finite, Z_TARGET)));
        return new BandProfile(z, sLag, sLoo);
    }

    private static double[] centres() {
        double[] out = new double[XEDGES.length - 1];
        for (int i = 0; i < out.length; i++) out[i] = 0.5 * (XEDGES[i] + XEDGES[i + 1]);
        return out;
    }
}
