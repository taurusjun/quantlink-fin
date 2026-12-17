package com.quantlink.fin.runtime.panel.center;

import java.util.Arrays;

/** NumPy calls the centre and its band rely on, each with NumPy's own edge behaviour. */
final class CenterMath {
    private CenterMath() {
    }

    /** {@code np.interp}: linear, clamped to the end values outside {@code xp}; NaN in, NaN out. */
    static double interp(double x, double[] xp, double[] fp) {
        if (Double.isNaN(x)) return Double.NaN;
        int n = xp.length;
        if (x <= xp[0]) return fp[0];
        if (x >= xp[n - 1]) return fp[n - 1];
        int hi = Arrays.binarySearch(xp, x);
        if (hi >= 0) return fp[hi];
        hi = -hi - 1;
        int lo = hi - 1;
        double slope = (fp[hi] - fp[lo]) / (xp[hi] - xp[lo]);
        return slope * (x - xp[lo]) + fp[lo];
    }

    /** NumPy's {@code median} over the finite values; NaN when there are none. */
    static double median(double[] values, int count) {
        if (count == 0) return Double.NaN;
        double[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        int mid = count / 2;
        return count % 2 == 0 ? 0.5 * (sorted[mid - 1] + sorted[mid]) : sorted[mid];
    }

    /** {@code d_build.robust_sigma}: 1.4826 MAD of the finite values, NaN when there are none. */
    static double robustSigma(double[] values, int count) {
        double[] finite = new double[count];
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (Double.isFinite(values[i])) finite[n++] = values[i];
        }
        if (n == 0) return Double.NaN;
        double med = median(finite, n);
        double[] deviation = new double[n];
        for (int i = 0; i < n; i++) deviation[i] = Math.abs(finite[i] - med);
        return 1.4826 * median(deviation, n);
    }

    /**
     * NumPy's {@code quantile} with the default linear method, including its
     * two-sided lerp; {@code values} must be finite and non-empty.
     */
    static double quantile(double[] values, int count, double q) {
        double[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        double position = q * (count - 1);
        int lo = (int) Math.floor(position);
        int hi = Math.min(lo + 1, count - 1);
        double t = position - lo;
        double a = sorted[lo];
        double b = sorted[hi];
        double diff = b - a;
        return t >= 0.5 ? b - diff * (1.0 - t) : a + diff * t;
    }

    /** Python's {@code max(a, b)}: {@code a} unless {@code b > a}, so a NaN first argument wins. */
    static double pyMax(double a, double b) {
        return b > a ? b : a;
    }
}
