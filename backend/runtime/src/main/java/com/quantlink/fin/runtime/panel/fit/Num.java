package com.quantlink.fin.runtime.panel.fit;

import java.util.Arrays;

/** Small numeric helpers shared by the fit; each mirrors the NumPy call it replaces. */
final class Num {
    private Num() {
    }

    /** NumPy's {@code median}: for an even count, the mean of the two middle values. */
    static double median(double[] values) {
        if (values.length == 0) return Double.NaN;
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int mid = sorted.length / 2;
        return sorted.length % 2 == 0
            ? 0.5 * (sorted[mid - 1] + sorted[mid])
            : sorted[mid];
    }

    /** NumPy's {@code std(ddof=1)}; NaN when fewer than three samples. */
    static double std(double[] values) {
        if (values.length < 2) return Double.NaN;
        double mean = 0;
        for (double v : values) mean += v;
        mean /= values.length;
        double sum = 0;
        for (double v : values) sum += (v - mean) * (v - mean);
        return Math.sqrt(sum / (values.length - 1));
    }

    static double clip(double value, double lo, double hi) {
        return Math.max(lo, Math.min(hi, value));
    }

    /** Writes {@code n} evenly spaced values from {@code lo} to {@code hi} inclusive. */
    static double[] linspace(double lo, double hi, int n) {
        double[] out = new double[n];
        if (n == 1) {
            out[0] = lo;
            return out;
        }
        double step = (hi - lo) / (n - 1);
        for (int i = 0; i < n; i++) out[i] = lo + i * step;
        // pin the ends: the reference grid is exact at both ends
        out[n - 1] = hi;
        return out;
    }

    /** NumPy's {@code gradient} on a uniformly spaced grid, edge order one. */
    static double[] gradient(double[] values, double spacing) {
        int n = values.length;
        double[] out = new double[n];
        if (n == 1) return out;
        out[0] = (values[1] - values[0]) / spacing;
        out[n - 1] = (values[n - 1] - values[n - 2]) / spacing;
        for (int i = 1; i < n - 1; i++) {
            out[i] = (values[i + 1] - values[i - 1]) / (2 * spacing);
        }
        return out;
    }
}
