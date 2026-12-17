package com.quantlink.fin.runtime.panel.fit;

/**
 * The residual layer of scheme C: a compactly supported cubic B-spline added to
 * the SVI skeleton, and the shrink factor that keeps the result arbitrage free.
 *
 * <pre>
 *   w_C(k) = w_skel(k) + alpha * sum_j c_j B_j(k/DOM) * W(k/DOM)
 *   W(u) = (1 - u^2)^3
 * </pre>
 *
 * <p>The window makes the residual zero with zero first and second derivative
 * at {@code ±DOM}, so the curve joins the skeleton smoothly and equals it
 * outside the domain. Only the six coefficients are fitted, by a linear ridge
 * regression, which is why this layer cannot fall into a different basin the
 * way refitting five SVI parameters to a smoothed grid does.</p>
 *
 * <p>{@code alpha} enforces the Durrleman condition {@code g(k) >= 0} — a
 * non-negative risk-neutral density — on a 201 point grid, by bisecting the
 * shrink factor from 1 down to 0. Where the full residual is already valid
 * {@code alpha} stays 1, so the residual is applied as fitted.</p>
 */
public final class CResidual {
    private CResidual() {
    }

    /** The fixed grid the curve is reported on, {@code ln(0.80)} to {@code ln(1.20)}. */
    public static double[] kgrid() {
        return Num.linspace(Math.log(0.80), Math.log(1.20), 161);
    }

    /** The finer grid the no-arbitrage check runs on. */
    public static double[] kcheck() {
        return Num.linspace(Math.log(0.80), Math.log(1.20), 201);
    }

    /** {@code W(k/DOM) = (1-u^2)^3}, zero outside {@code |u| <= 1}. */
    static double window(double k, double dom) {
        double u = k / dom;
        if (Math.abs(u) > 1.0) return 0.0;
        double base = 1.0 - u * u;
        return base * base * base;
    }

    /** Clamped knot vector for {@code nb} cubic basis functions. */
    static double[] knots(int nb, int degree) {
        int innerCount = nb - degree + 1;
        double[] inner = Num.linspace(-1.0, 1.0, innerCount);
        int total = nb + degree + 1;
        int repeated = degree + 1;
        double[] knots = new double[total];
        for (int i = 0; i < repeated; i++) {
            knots[i] = -1.0;
            knots[total - 1 - i] = 1.0;
        }
        for (int i = 1; i < innerCount - 1; i++) knots[repeated + i - 1] = inner[i];
        return knots;
    }

    /**
     * The {@code (n, nb)} design matrix {@code B_j(k/DOM)}.
     *
     * <p>Clamped cubic B-splines, {@code nb = 6}: the knots are {@code -1} and
     * {@code 1} four times each with two interior knots, so the basis is
     * partitioned on the interior and the endpoint values are 1 for the first
     * and last functions. That is what makes the residual exactly zero at the
     * window edge.</p>
     */
    static double[][] basis(double[] k, double dom, int nb, int degree, double[] knots) {
        double[][] out = new double[k.length][nb];
        int lastSpan = nb - 1;
        for (int row = 0; row < k.length; row++) {
            double u = Num.clip(k[row] / dom, -1.0, 1.0);
            int span = findSpan(u, degree, knots, lastSpan);
            double[] values = basisFunctions(u, span, degree, knots);
            for (int j = 0; j < values.length; j++) {
                int index = span - degree + j;
                if (index >= 0 && index < nb) out[row][index] = values[j];
            }
        }
        return out;
    }

    /** Piegl & Tiller, The NURBS Book, A2.1. */
    private static int findSpan(double u, int degree, double[] knots, int lastSpan) {
        if (u >= knots[lastSpan + 1]) return lastSpan;
        if (u <= knots[degree]) return degree;
        int low = degree;
        int high = lastSpan + 1;
        int mid = (low + high) / 2;
        while (u < knots[mid] || u >= knots[mid + 1]) {
            if (u < knots[mid]) {
                high = mid;
            } else {
                low = mid;
            }
            mid = (low + high) / 2;
        }
        return mid;
    }

    /** Piegl & Tiller, A2.2: the degree+1 non-zero basis functions at {@code u}. */
    private static double[] basisFunctions(double u, int span, int degree, double[] knots) {
        double[] n = new double[degree + 1];
        double[] left = new double[degree + 1];
        double[] right = new double[degree + 1];
        n[0] = 1.0;
        for (int j = 1; j <= degree; j++) {
            left[j] = u - knots[span + 1 - j];
            right[j] = knots[span + j] - u;
            double saved = 0.0;
            for (int r = 0; r < j; r++) {
                double denominator = right[r + 1] + left[j - r];
                double temp = denominator == 0 ? 0.0 : n[r] / denominator;
                n[r] = saved + right[r + 1] * temp;
                saved = left[j - r] * temp;
            }
            n[j] = saved;
        }
        return n;
    }

    /** {@code sum_j c_j B_j(k/DOM) W(k/DOM)}. */
    static double[] delta(double[] k, double[] c, double dom, int nb, int degree, double[] knots) {
        double[] out = new double[k.length];
        addDelta(k, c, dom, nb, degree, knots, out);
        return out;
    }

    /** Adds the residual to {@code into}, in place. */
    static void addDelta(double[] k, double[] c, double dom, int nb, int degree, double[] knots,
                         double[] into) {
        if (c == null) return;
        double[][] b = basis(k, dom, nb, degree, knots);
        for (int row = 0; row < k.length; row++) {
            double w = window(k[row], dom);
            if (w == 0) continue;
            double sum = 0;
            for (int j = 0; j < nb; j++) sum += c[j] * b[row][j];
            into[row] += sum * w;
        }
    }

    /**
     * Weighted ridge regression of the market residual onto the basis,
     * restricted to {@code |k| <= DOM}, with the leave-one-out error of every
     * point that constrained it ({@code c_smile.fit_c_with_loo}).
     *
     * <p>The residual layer deliberately absorbs the in-sample error of the
     * market mids, so a band built from in-sample residuals would collapse to
     * zero. The leave-one-out error comes from the hat matrix of the linear
     * ridge fit, {@code h = D (A^T A)^-1 D^T}:
     * {@code loo_w = (r - D c) / (1 - h)}, converted to vol by the delta method
     * {@code loo_iv = loo_w / (2 iv tau)}.</p>
     *
     * @param skeleton total variance of the skeleton at each market point
     * @param ks       market log-moneyness
     * @param ivMid    market mid vol, in decimals
     * @return the coefficients, or none when fewer than {@code nb} points are in
     *         the domain (then the curve is pure skeleton)
     */
    static Fit fit(double[] skeleton, double[] ks, double[] ivMid, double tau,
                   FitConfig config) {
        int nb = config.nb();
        int degree = 3;
        double[] knots = knots(nb, degree);
        boolean[] inside = new boolean[ks.length];
        int used = 0;
        for (int i = 0; i < ks.length; i++) {
            inside[i] = Math.abs(ks[i]) <= config.dom()
                && Double.isFinite(ivMid[i]) && Double.isFinite(skeleton[i]);
            if (inside[i]) used++;
        }
        if (used < nb) return Fit.none(used);

        int[] index = new int[used];
        double[] residual = new double[used];
        double[][] design = new double[used][nb];
        double[][] basisAll = basis(ks, config.dom(), nb, degree, knots);
        int at = 0;
        for (int i = 0; i < ks.length; i++) {
            if (!inside[i]) continue;
            index[at] = i;
            residual[at] = ivMid[i] * ivMid[i] * tau - skeleton[i];
            double w = window(ks[i], config.dom());
            for (int j = 0; j < nb; j++) design[at][j] = basisAll[i][j] * w;
            at++;
        }

        // A^T A = D^T D + lam I, A^T b = D^T residual; the ridge comes from the
        // sqrt(lam) identity rows of A. The extra 1e-12 keeps the inverse stable
        // when two basis functions are nearly collinear on a narrow point set.
        double[][] normal = new double[nb][nb];
        double[] rhs = new double[nb];
        for (int row = 0; row < used; row++) {
            for (int a = 0; a < nb; a++) {
                if (design[row][a] == 0) continue;
                rhs[a] += design[row][a] * residual[row];
                for (int b = 0; b < nb; b++) normal[a][b] += design[row][a] * design[row][b];
            }
        }
        for (int a = 0; a < nb; a++) {
            normal[a][a] += config.lam() + 1e-12;
        }
        double[][] inverse = invert(normal);
        if (inverse == null) return Fit.none(used);
        double[] c = new double[nb];
        for (int a = 0; a < nb; a++) {
            for (int b = 0; b < nb; b++) c[a] += inverse[a][b] * rhs[b];
        }

        double[] loo = new double[used];
        for (int row = 0; row < used; row++) {
            double fitted = 0;
            double hat = 0;
            for (int a = 0; a < nb; a++) {
                fitted += design[row][a] * c[a];
                double projected = 0;
                for (int b = 0; b < nb; b++) projected += inverse[a][b] * design[row][b];
                hat += design[row][a] * projected;
            }
            hat = Num.clip(hat, 0.0, 0.99);
            double looVariance = (residual[row] - fitted) / (1.0 - hat);
            double iv = Math.max(ivMid[index[row]], 1e-6);
            loo[row] = looVariance / (2.0 * iv * tau);
        }
        return new Fit(c, used, index, loo);
    }

    /**
     * Coefficients of the residual, with the number of market points that
     * constrained them; {@code index[i]} is the market point whose
     * leave-one-out vol error is {@code loo[i]}.
     */
    public record Fit(double[] coefficients, int pointsInDomain, int[] index, double[] loo) {
        static Fit none(int pointsInDomain) {
            return new Fit(null, pointsInDomain, new int[0], new double[0]);
        }
    }

    /** The Durrleman condition; non-negative everywhere means no butterfly arbitrage. */
    static double[] durrleman(double[] k, double[] w, double spacing) {
        double[] safe = new double[w.length];
        for (int i = 0; i < w.length; i++) safe[i] = Math.max(w[i], 1e-12);
        double[] first = Num.gradient(safe, spacing);
        double[] second = Num.gradient(first, spacing);
        double[] g = new double[k.length];
        for (int i = 0; i < k.length; i++) {
            double term = 1.0 - k[i] * first[i] / (2.0 * safe[i]);
            g[i] = term * term
                - first[i] * first[i] / 4.0 * (1.0 / safe[i] + 0.25)
                + second[i] / 2.0;
        }
        return g;
    }

    /**
     * Largest shrink factor in a 21 point sweep of {@code [0, 1]} that keeps
     * {@code g >= 0} inside the domain, or 1 when the full residual already
     * does.
     *
     * <p>The threshold is the raw curve's own worst value when that value is
     * already negative, so shrinking never has to fix a violation the skeleton
     * itself carries — it only removes what the residual added.</p>
     */
    static double shrink(double[] kchk, double[] skeletonCheck, double[] c, boolean[] domain,
                         FitConfig config, double spacing) {
        double[] d = delta(kchk, c, config.dom(), config.nb(), 3, knots(config.nb(), 3));
        double[] raw = durrleman(kchk, skeletonCheck, spacing);
        boolean any = false;
        double worst = 0;
        for (int i = 0; i < kchk.length; i++) {
            if (!domain[i]) continue;
            if (!any) {
                worst = raw[i];
                any = true;
            } else {
                worst = Math.min(worst, raw[i]);
            }
        }
        if (!any) return 1.0;
        double crit = Math.min(worst, 0.0) - 1e-9;

        double[] candidate = new double[kchk.length];
        double[] grid = Num.linspace(1.0, 0.0, 21);
        for (double alpha : grid) {
            for (int i = 0; i < kchk.length; i++) candidate[i] = skeletonCheck[i] + alpha * d[i];
            double[] g = durrleman(kchk, candidate, spacing);
            double min = Double.POSITIVE_INFINITY;
            for (int i = 0; i < kchk.length; i++) {
                if (domain[i]) min = Math.min(min, g[i]);
            }
            if (min >= crit) return alpha;
        }
        return 0.0;
    }

    /** Gauss-Jordan inverse with partial pivoting of the small ridge matrix; null when singular. */
    private static double[][] invert(double[][] a) {
        int n = a.length;
        double[][] m = new double[n][2 * n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n + i] = 1.0;
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) {
                if (Math.abs(m[row][col]) > Math.abs(m[pivot][col])) pivot = row;
            }
            if (Math.abs(m[pivot][col]) < 1e-300) return null;
            double[] swap = m[col];
            m[col] = m[pivot];
            m[pivot] = swap;
            double scale = m[col][col];
            for (int j = 0; j < 2 * n; j++) m[col][j] /= scale;
            for (int row = 0; row < n; row++) {
                if (row == col) continue;
                double factor = m[row][col];
                if (factor == 0) continue;
                for (int j = 0; j < 2 * n; j++) m[row][j] -= factor * m[col][j];
            }
        }
        double[][] out = new double[n][n];
        for (int i = 0; i < n; i++) System.arraycopy(m[i], n, out[i], 0, n);
        return out;
    }
}
