package com.quantlink.fin.runtime.panel.fit;

/**
 * Bounded nonlinear least squares: Levenberg-Marquardt with the parameters
 * mapped into the unit box so the step size does not depend on whether a
 * parameter is an intercept of order 0.01 or a slope of order 1.
 *
 * <p>This replaces SciPy's {@code least_squares(method="trf")} that the
 * reference uses. It is not the same algorithm — trf keeps a trust region and
 * handles active bounds properly, this one projects into the box and damps the
 * normal equations — so the fitted parameters may differ in the last digits.
 * What has to agree is the resulting curve, which is what the golden fixture
 * checks. The problem is small (five parameters, a few dozen points) and warm
 * started, so a damped Gauss-Newton settles in a handful of steps.</p>
 */
final class BoundedLm {
    /** Residual vector at one parameter vector. */
    interface Residuals {
        double[] value(double[] theta);
    }

    /** Jacobian at one parameter vector: one row per residual. */
    interface Jacobian {
        double[][] value(double[] theta);
    }

    private BoundedLm() {
    }

    /**
     * Minimises the sum of squared residuals inside the box.
     *
     * @return the best parameter vector found; the caller's start when no step
     *         improved on it
     */
    static double[] solve(Residuals residuals, Jacobian jacobian, double[] start,
                          double[] lo, double[] hi, int maxEvaluations) {
        int n = start.length;
        double[] scale = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            scale[i] = Math.max(hi[i] - lo[i], 1e-12);
            y[i] = Num.clip((start[i] - lo[i]) / scale[i], 0.0, 1.0);
        }
        double[] x = unmap(y, lo, scale);
        double[] r = residuals.value(x);
        double cost = sumSquares(r);
        double lambda = 1e-3;
        int evaluations = 1;

        for (int iteration = 0; iteration < maxEvaluations; iteration++) {
            if (evaluations >= maxEvaluations) break;
            double[] rCur = residuals.value(x);
            double[][] jRaw = jacobian.value(x);
            evaluations++;
            if (jRaw.length != rCur.length) {
                throw new IllegalStateException(
                    "jacobian has " + jRaw.length + " rows for " + rCur.length + " residuals");
            }
            // chain rule from the box coordinates
            double[][] j = new double[jRaw.length][n];
            for (int row = 0; row < jRaw.length; row++) {
                for (int col = 0; col < n; col++) j[row][col] = jRaw[row][col] * scale[col];
            }

            double[][] normal = new double[n][n];
            double[] gradient = new double[n];
            for (int row = 0; row < j.length; row++) {
                for (int a = 0; a < n; a++) {
                    if (j[row][a] == 0) continue;
                    gradient[a] += j[row][a] * rCur[row];
                    for (int b = a; b < n; b++) normal[a][b] += j[row][a] * j[row][b];
                }
            }
            for (int a = 0; a < n; a++) {
                for (int b = 0; b < a; b++) normal[a][b] = normal[b][a];
            }

            boolean stepped = false;
            while (evaluations < maxEvaluations && lambda < 1e12) {
                double[][] damped = new double[n][n];
                double[] rhs = new double[n];
                for (int a = 0; a < n; a++) {
                    for (int b = 0; b < n; b++) damped[a][b] = normal[a][b];
                    damped[a][a] += lambda * Math.max(normal[a][a], 1e-12) + 1e-12;
                    rhs[a] = -gradient[a];
                }
                double[] delta = solveLinear(damped, rhs);
                if (delta == null) {
                    lambda *= 10;
                    continue;
                }
                double[] trialY = new double[n];
                double step = 0;
                for (int a = 0; a < n; a++) {
                    trialY[a] = Num.clip(y[a] + delta[a], 0.0, 1.0);
                    step = Math.max(step, Math.abs(trialY[a] - y[a]));
                }
                if (step < 1e-12) break;
                double[] trialX = unmap(trialY, lo, scale);
                double[] trialR = residuals.value(trialX);
                evaluations++;
                double trialCost = sumSquares(trialR);
                if (trialCost < cost) {
                    y = trialY;
                    x = trialX;
                    cost = trialCost;
                    lambda = Math.max(lambda / 3.0, 1e-12);
                    stepped = true;
                    break;
                }
                lambda *= 10;
            }
            if (!stepped) break;
        }
        return x;
    }

    private static double[] unmap(double[] y, double[] lo, double[] scale) {
        double[] x = new double[y.length];
        for (int i = 0; i < y.length; i++) x[i] = lo[i] + y[i] * scale[i];
        return x;
    }

    private static double sumSquares(double[] values) {
        double sum = 0;
        for (double v : values) sum += v * v;
        return sum;
    }

    /** Gaussian elimination with partial pivoting; null when the matrix is singular. */
    private static double[] solveLinear(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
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
            double diagonal = m[col][col];
            for (int row = col + 1; row < n; row++) {
                double factor = m[row][col] / diagonal;
                if (factor == 0) continue;
                for (int k = col; k <= n; k++) m[row][k] -= factor * m[col][k];
            }
        }
        double[] solution = new double[n];
        for (int row = n - 1; row >= 0; row--) {
            double sum = m[row][n];
            for (int col = row + 1; col < n; col++) sum -= m[row][col] * solution[col];
            solution[row] = sum / m[row][row];
        }
        return solution;
    }
}
