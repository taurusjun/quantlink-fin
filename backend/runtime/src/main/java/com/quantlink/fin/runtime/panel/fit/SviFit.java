package com.quantlink.fin.runtime.panel.fit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Fits the raw SVI skeleton {@code w(k) = a + b(rho(k-m) + sqrt((k-m)^2 + sig^2))}
 * to one frame of merged quotes.
 *
 * <p>Three things in here matter more than the minimiser:</p>
 * <ul>
 *   <li><b>Warm start.</b> The previous frame's parameters are the first start,
 *       so the surface cannot jump to a different basin between two ticks.</li>
 *   <li><b>Wing tie-break.</b> With quotes clustered near the money the wings
 *       are unconstrained, and many {@code (b, sig)} pairs fit the observed
 *       region equally well while extrapolating to wildly different vols. Among
 *       candidates within 15% of the best residual the flattest wing wins, which
 *       breaks that degeneracy without touching the fitted region.</li>
 *   <li><b>{@code w_min >= 0}.</b> A curve that goes negative somewhere has no
 *       real vol there. The penalty inside the fit nudges it back, and a
 *       candidate that still violates the floor is only accepted when no
 *       equally good one is feasible.</li>
 * </ul>
 */
public final class SviFit {
    static final double[] BOUNDS_LO = {-1.0, 1e-6, -0.999, -1.0, 0.02};
    static final double[] BOUNDS_HI = {3.0, 2.0, 0.999, 1.0, 2.0};
    static final double SIG_FLOOR_ABS = 0.005;
    static final double SIG_FLOOR_C = 0.4;
    static final double A_BOX_W_SCALE = 4.0;
    static final double W_FLOOR = 1e-6;
    static final double OUTLIER_SIGMA = 3.0;
    static final int NEED = 6;
    static final int MAX_NFEV = 500;

    private SviFit() {
    }

    /** The five raw SVI parameters. */
    public record Svi(double a, double b, double rho, double m, double sig) {
        /** Total variance at log-moneyness {@code k}. */
        public double w(double k) {
            double km = k - m;
            return a + b * (rho * km + Math.sqrt(km * km + sig * sig));
        }

        /** Vol at log-moneyness {@code k}. */
        public double iv(double k, double tau) {
            return Math.sqrt(Math.max(w(k), 1e-12) / Math.max(tau, 1e-12));
        }

        /** Vol at the normalised coordinate {@code x = k/sqrt(tau)}. */
        public double ivAtX(double x, double tau) {
            return iv(x * Math.sqrt(tau), tau);
        }

        /** Smallest total variance the curve reaches, {@code a + b*sig*sqrt(1-rho^2)}. */
        public double minVariance() {
            return a + b * sig * Math.sqrt(Math.max(1.0 - rho * rho, 0.0));
        }

        public double[] params() {
            return new double[]{a, b, rho, m, sig};
        }

        static Svi of(double[] theta) {
            return new Svi(theta[0], theta[1], theta[2], theta[3], theta[4]);
        }
    }

    /**
     * Fits one frame.
     *
     * @param points classified points of the frame
     * @param tau    years to expiry
     * @param prev   previous frame's parameters, or null for a cold start
     * @return the fit, or null when the frame has too few two-sided quotes or
     *         no candidate came out finite
     */
    public static Svi fit(List<SmilePoint> points, double tau, Svi prev) {
        List<SmilePoint> selected = new ArrayList<>();
        for (SmilePoint point : points) {
            if (point.kind() == SmilePoint.Kind.BOTH && !Double.isNaN(point.iv())) {
                selected.add(point);
            }
        }
        if (selected.size() < NEED) return null;

        // Robust pre-drop. Deep wings in the first frame of a night session
        // routinely produce fake high vols from wide quotes; a nonlinear fit
        // would take them for real curvature and lock into an exploding wing.
        if (selected.size() >= 8) {
            double[] ivs = selected.stream().mapToDouble(SmilePoint::iv).toArray();
            double median = Num.median(ivs);
            double[] deviations = new double[ivs.length];
            for (int i = 0; i < ivs.length; i++) deviations[i] = Math.abs(ivs[i] - median);
            double mad = Num.median(deviations) * 1.4826;
            if (mad > 0) {
                List<SmilePoint> kept = new ArrayList<>(selected.size());
                for (SmilePoint point : selected) {
                    if (Math.abs(point.iv() - median) <= OUTLIER_SIGMA * mad) kept.add(point);
                }
                if (kept.size() >= NEED && kept.size() < selected.size()) selected = kept;
            }
        }

        int n = selected.size();
        double[] x = new double[n];
        double[] y = new double[n];
        double[] weights = new double[n];
        double[] k = new double[n];
        for (int i = 0; i < n; i++) {
            SmilePoint point = selected.get(i);
            x[i] = point.x();
            y[i] = point.iv();
            weights[i] = point.weight();
            k[i] = point.x() * Math.sqrt(tau);
        }

        double[] lo = BOUNDS_LO.clone();
        double[] hi = BOUNDS_HI.clone();
        double sigmaAtm = Num.median(y);
        // A is allowed to go negative: it trades off against b and the level, and
        // clamping it at zero was measured to crush the ATM level on short dates.
        // The real constraint is w_min >= 0, applied here and as a penalty below.
        double wScale = Math.max(sigmaAtm * sigmaAtm * tau, 1e-6);
        lo[0] = -A_BOX_W_SCALE * wScale;
        // A fixed floor on sig would be larger than the observed k span on short
        // dates, making sig unidentifiable and pinned at the bound.
        lo[4] = Math.max(SIG_FLOOR_ABS, SIG_FLOOR_C * sigmaAtm * Math.sqrt(tau));

        double xObsMax = 0;
        for (double value : x) xObsMax = Math.max(xObsMax, Math.abs(value));
        double[] xProbe = {-1.25 * xObsMax, 1.25 * xObsMax};

        // Every round of every start is a candidate; winner is picked below.
        double[] kFull = k;
        double[] yFull = y;
        List<Candidate> candidates = new ArrayList<>();
        for (double[] start : starts(yFull, tau, prev)) {
            for (Candidate candidate : fitFrom(start, x, yFull, weights, kFull, tau, lo, hi)) {
                double[] residual = residuals(candidate.theta, kFull, yFull, tau);
                double[] absolute = new double[residual.length];
                for (int i = 0; i < residual.length; i++) absolute[i] = Math.abs(residual[i]);
                candidate.score = Num.median(absolute);
                Svi svi = Svi.of(candidate.theta);
                candidate.wing = 0.5 * (svi.ivAtX(xProbe[0], tau) + svi.ivAtX(xProbe[1], tau));
                candidates.add(candidate);
            }
        }
        if (candidates.isEmpty()) return null;

        double best = Double.POSITIVE_INFINITY;
        for (Candidate candidate : candidates) best = Math.min(best, candidate.score);
        double band = Math.max(0.15 * best, 1e-4);
        List<Candidate> near = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.score <= best + band) near.add(candidate);
        }
        List<Candidate> feasible = new ArrayList<>();
        for (Candidate candidate : near) {
            Svi svi = Svi.of(candidate.theta);
            boolean lee = candidate.theta[1] * (1 + Math.abs(candidate.theta[2])) <= 2.0 + 1e-9;
            if (svi.minVariance() >= W_FLOOR && lee) feasible.add(candidate);
        }
        List<Candidate> pool = feasible.isEmpty() ? near : feasible;
        pool.sort(Candidate.PREFERENCE);
        Candidate picked = pool.get(0);

        // One-sided quotes are deliberately not applied. The reference has a
        // refit for them (quoting/svi_smile.py, the `if vx:` block), but it
        // references `pen` and `w_typ`, which are locals of the nested
        // `_fit_from` and out of scope there, so it raises NameError on its
        // first evaluation — and the surrounding `except Exception: pass`
        // swallows it. The reference therefore ships the skeleton fit
        // unchanged whenever a one-sided quote violates the curve, and this
        // port reproduces that rather than the intent, because the panel has to
        // draw the curve the research measured. Effective only where a
        // one-sided quote is violated; see docs/architecture for the note.
        return Svi.of(picked.theta);
    }

    private static double[][] starts(double[] y, double tau, Svi prev) {
        double min = Double.POSITIVE_INFINITY;
        for (double value : y) min = Math.min(min, value * value * tau);
        double aFloor = Math.max(min * 0.5, 1e-4);
        List<double[]> starts = new ArrayList<>(3);
        if (prev != null) {
            double[] params = prev.params();
            if (allFinite(params)) starts.add(params);
        }
        starts.add(new double[]{aFloor, 0.1, 0.0, 0.0, 0.15});
        starts.add(new double[]{aFloor, 0.35, -0.3, 0.0, 0.12});
        return starts.toArray(new double[0][]);
    }

    /**
     * One start, with the 3-sigma outlier loop. Every round's solution is kept
     * as a candidate, not just the last: refitting after dropping points can
     * slide along the degenerate manifold towards an exploding wing, and the
     * earlier solution is often the better curve.
     */
    private static List<Candidate> fitFrom(double[] start, double[] x, double[] y,
                                            double[] weights, double[] k, double tau,
                                            double[] lo, double[] hi) {
        List<Candidate> out = new ArrayList<>(3);
        double[] x0 = new double[start.length];
        for (int i = 0; i < start.length; i++) {
            x0[i] = Num.clip(start[i], BOUNDS_LO[i] + 1e-9, BOUNDS_HI[i] - 1e-9);
        }
        double[] xx = x;
        double[] yy = y;
        double[] ww = weights;
        double[] kk = k;
        for (int round = 0; round < 3; round++) {
            double[] theta = solveWeighted(x0, xx, yy, ww, kk, tau, lo, hi);
            out.add(new Candidate(theta));

            double[] res = residuals(theta, kk, yy, tau);
            double sd = res.length > 2 ? Num.std(res) : Double.NaN;
            if (Double.isFinite(sd) && sd > 0) {
                boolean[] bad = new boolean[res.length];
                int badCount = 0;
                for (int i = 0; i < res.length; i++) {
                    bad[i] = Math.abs(res[i]) > OUTLIER_SIGMA * sd;
                    if (bad[i]) badCount++;
                }
                if (badCount > 0 && res.length - badCount >= NEED) {
                    xx = filter(xx, bad);
                    yy = filter(yy, bad);
                    ww = filter(ww, bad);
                    kk = new double[xx.length];
                    for (int i = 0; i < xx.length; i++) kk[i] = xx[i] * Math.sqrt(tau);
                    x0 = theta;
                    continue;
                }
            }
            break;
        }
        return out;
    }

    private static double[] solveWeighted(double[] start, double[] xx, double[] yy,
                                          double[] ww, double[] kk, double tau,
                                          double[] lo, double[] hi) {
        final double[] fx = xx, fy = yy, fw = ww, fk = kk;
        double wTyp = Math.max(Num.median(fy) * Num.median(fy) * tau, 1e-9);
        double pen = Math.sqrt(Math.max(wTyp, 1e-6));
        BoundedLm.Residuals function = theta -> withPenalty(
            weightedResiduals(theta, fk, fy, tau, fw), penalty(theta, pen, wTyp));
        BoundedLm.Jacobian jacobian = theta -> withPenaltyRows(
            weightedJacobian(theta, fk, fw, tau), penaltyGradient(theta, pen, wTyp));
        return BoundedLm.solve(function, jacobian, start, lo, hi, MAX_NFEV);
    }

    /** IV residuals at the given points, in vol units. */
    static double[] residuals(double[] theta, double[] k, double[] iv, double tau) {
        Svi svi = Svi.of(theta);
        double[] out = new double[k.length];
        for (int i = 0; i < k.length; i++) out[i] = svi.iv(k[i], tau) - iv[i];
        return out;
    }

    /** IV residuals multiplied by the square root of each point's weight. */
    private static double[] weightedResiduals(double[] theta, double[] k, double[] iv,
                                              double tau, double[] weights) {
        double[] raw = residuals(theta, k, iv, tau);
        double[] out = new double[k.length];
        for (int i = 0; i < k.length; i++) out[i] = Math.sqrt(weights[i]) * raw[i];
        return out;
    }

    /**
     * {@code d IV / d theta} for the five parameters, weighted like the
     * residuals. The fit works in vol, so each derivative of variance is divided
     * by {@code 2*IV*tau}; the {@code 0.01} floor on IV only guards the
     * pathological points, a normal smile is far above it.
     */
    static double[][] weightedJacobian(double[] theta, double[] k, double[] weights, double tau) {
        double a = theta[0], b = theta[1], rho = theta[2], m = theta[3], sig = theta[4];
        double[][] out = new double[k.length][5];
        for (int i = 0; i < k.length; i++) {
            double km = k[i] - m;
            double root = Math.sqrt(km * km + sig * sig);
            double w = Math.max(a + b * (rho * km + root), 1e-12);
            double iv = Math.max(Math.sqrt(w / Math.max(tau, 1e-12)), 0.01);
            double coef = 1.0 / (2.0 * iv * tau);
            double scale = Math.sqrt(weights[i]);
            out[i][0] = scale * coef;
            out[i][1] = scale * coef * (rho * km + root);
            out[i][2] = scale * coef * (b * km);
            out[i][3] = scale * coef * (-b * (rho + km / root));
            out[i][4] = scale * coef * (b * sig / root);
        }
        return out;
    }

    /** {@code a + b*sig*sqrt(1-rho^2)}; what has to stay non-negative. */
    private static double minVariance(double[] theta) {
        return theta[0] + theta[1] * theta[4]
            * Math.sqrt(Math.max(1.0 - theta[2] * theta[2], 0.0));
    }

    private static double penalty(double[] theta, double pen, double wTyp) {
        if (pen <= 0) return 0;
        double gap = W_FLOOR - minVariance(theta);
        return gap > 0 ? pen * gap / Math.max(wTyp, 1e-9) : 0;
    }

    private static double[][] penaltyGradient(double[] theta, double pen, double wTyp) {
        if (pen <= 0) return new double[0][5];
        double gap = W_FLOOR - minVariance(theta);
        if (gap <= 0) return new double[0][5];
        double b = theta[1], rho = theta[2], sig = theta[4];
        double sg = Math.sqrt(Math.max(1.0 - rho * rho, 1e-12));
        double[] gradient = {1.0, sig * sg, b * sig * (-rho / sg), sig * sg, b * sg};
        double scale = pen / Math.max(wTyp, 1e-9);
        double[][] out = new double[1][5];
        for (int i = 0; i < 5; i++) out[0][i] = -scale * gradient[i];
        return out;
    }

    private static double[] withPenalty(double[] residuals, double penalty) {
        if (penalty == 0) return residuals;
        double[] out = new double[residuals.length + 1];
        System.arraycopy(residuals, 0, out, 0, residuals.length);
        out[residuals.length] = penalty;
        return out;
    }

    private static double[][] withPenaltyRows(double[][] rows, double[][] extra) {
        if (extra.length == 0) return rows;
        double[][] out = new double[rows.length + extra.length][];
        System.arraycopy(rows, 0, out, 0, rows.length);
        System.arraycopy(extra, 0, out, rows.length, extra.length);
        return out;
    }

    private static boolean allFinite(double[] values) {
        for (double value : values) {
            if (!Double.isFinite(value)) return false;
        }
        return true;
    }

    private static double[] filter(double[] values, boolean[] drop) {
        int keep = 0;
        for (boolean dropped : drop) if (!dropped) keep++;
        double[] out = new double[keep];
        int at = 0;
        for (int i = 0; i < values.length; i++) {
            if (!drop[i]) out[at++] = values[i];
        }
        return out;
    }

    /** One fitted curve considered for this frame. */
    private static final class Candidate {
        /** Flattest wing first, then residual, then the smaller b. */
        static final Comparator<Candidate> PREFERENCE = Comparator
            .comparingDouble((Candidate c) -> Math.round(c.wing * 1e6) / 1e6)
            .thenComparingDouble(c -> c.score)
            .thenComparingDouble(c -> c.theta[1]);

        final double[] theta;
        double score;
        double wing;

        Candidate(double[] theta) {
            this.theta = theta;
        }
    }
}
