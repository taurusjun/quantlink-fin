package com.quantlink.fin.runner.volrev;

import java.util.Arrays;

/**
 * Research {@code quoting/live_center.robust_half_spread} for one frame.
 *
 * <p>The raw half spread of a wing quote is often a dirty print several vol
 * points wide; feeding it to theta would close the band around exactly the
 * quotes that need it. Within one frame, across strikes: drop as reference the
 * points above {@code max(6 x frame median, 0.015)}, then take each point's
 * reference as the median of the clean points within {@code nbh} in
 * {@code x = ln(K/F)/sqrt(tau)}, or the nearest clean point when none is that
 * close. A point is only ever lowered to its reference, never raised.</p>
 */
final class HalfSpread {
    static final double OUTLIER_MULT = 6.0;
    static final double OUTLIER_FLOOR = 0.015;

    private HalfSpread() {
    }

    /**
     * @param x  {@code ln(K/F)/sqrt(tau)} of each row
     * @param hs raw half spread in vol of each row
     * @return the robust half spread, same order; non-finite inputs pass through
     */
    static double[] robust(double[] x, double[] hs, double nbh) {
        int n = x.length;
        double[] out = hs.clone();
        int count = 0;
        for (int i = 0; i < n; i++) if (Double.isFinite(x[i]) && Double.isFinite(hs[i])) count++;
        if (count == 0) return out;
        Integer[] order = new Integer[count];
        int at = 0;
        for (int i = 0; i < n; i++) if (Double.isFinite(x[i]) && Double.isFinite(hs[i])) order[at++] = i;
        double[] h = new double[count];
        for (int i = 0; i < count; i++) h[i] = hs[order[i]];
        double cap = Math.max(OUTLIER_MULT * median(h, 0, count), OUTLIER_FLOOR);
        boolean[] ref = new boolean[count];
        int refCount = 0;
        for (int i = 0; i < count; i++) {
            ref[i] = h[i] <= cap;
            if (ref[i]) refCount++;
        }
        if (refCount < 2) {
            Arrays.fill(ref, true);
            refCount = count;
        }
        // sort by x, stable (numpy argsort default is quicksort, but x ties do not occur within a chain)
        Integer[] byX = new Integer[count];
        for (int i = 0; i < count; i++) byX[i] = i;
        Arrays.sort(byX, (a, b) -> Double.compare(x[order[a]], x[order[b]]));
        double[] refX = new double[refCount];
        double[] refH = new double[refCount];
        int r = 0;
        for (int i = 0; i < count; i++) {
            int k = byX[i];
            if (ref[k]) {
                refX[r] = x[order[k]];
                refH[r] = hs[order[k]];
                r++;
            }
        }
        for (int i = 0; i < count; i++) {
            int row = order[byX[i]];
            double xs = x[row];
            int lo = lowerBound(refX, xs - nbh);
            int hi = upperBound(refX, xs + nbh);
            double reference;
            if (hi - lo > 0) {
                reference = median(Arrays.copyOfRange(refH, lo, hi), 0, hi - lo);
            } else {
                int best = 0;
                for (int j = 1; j < refCount; j++) {
                    if (Math.abs(refX[j] - xs) < Math.abs(refX[best] - xs)) best = j;
                }
                reference = refH[best];
            }
            if (hs[row] > reference) out[row] = reference;
        }
        return out;
    }

    private static double median(double[] values, int from, int to) {
        double[] copy = Arrays.copyOfRange(values, from, to);
        Arrays.sort(copy);
        int n = copy.length;
        return n % 2 == 1 ? copy[n / 2] : 0.5 * (copy[n / 2 - 1] + copy[n / 2]);
    }

    /** numpy searchsorted side='left'. */
    private static int lowerBound(double[] sorted, double value) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] < value) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    /** numpy searchsorted side='right'. */
    private static int upperBound(double[] sorted, double value) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] <= value) lo = mid + 1; else hi = mid;
        }
        return lo;
    }
}
