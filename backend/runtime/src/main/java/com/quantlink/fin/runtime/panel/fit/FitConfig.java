package com.quantlink.fin.runtime.panel.fit;

/**
 * Constants of the reference instant-C curve.
 *
 * <p>Every value here is copied from the research implementation
 * ({@code quoting/svi_smile.py}, {@code quoting/live_smile.py},
 * {@code quoting/c_smile.py} and {@code scripts/tmp/make_d_band_html.py}) and is
 * not meant to be tuned independently: the curve the panel draws has to be the
 * curve the research measured, so the two only stay comparable while these
 * numbers agree.</p>
 *
 * <p>The two caps that gate a frame scale with {@code 1/sqrt(tau)}: an IV
 * spread is roughly proportional to {@code 1/sqrt(tau)} at fixed premium
 * noise, so a fixed cap would reject every short-dated frame and accept every
 * long-dated one. {@code tau0 = 0.082} (about 30 days) is the frame the caps
 * were calibrated on; the point-count thresholds deliberately do not scale.</p>
 *
 * @param spreadCap0 IV spread below which a quote counts as liquid, at tau0
 * @param medSpCap0  cap on a frame's median IV spread, at tau0
 * @param tau0       calibration horizon, years
 * @param normNLiquidity at least this many liquid quotes for a normal frame
 * @param normSide   at least this many liquid quotes on each wing
 * @param normNAtm   at least this many quotes inside |k| &lt;= 0.05
 * @param lam        ridge weight of the spline residual
 * @param dom        support radius of the spline residual, in log-moneyness
 * @param nb         number of cubic B-spline basis functions
 * @param clipIv     cap on the residual, in vol, at 2*std of the raw curve
 * @param minSide    at least this many quotes on each side for a technical fit
 */
public record FitConfig(double spreadCap0, double medSpCap0, double tau0,
                        int normNLiquidity, int normSide, int normNAtm,
                        double lam, double dom, int nb, double clipIv, int minSide) {
    /** The reference configuration; the golden fixture was generated with it. */
    public static final FitConfig DEFAULT =
        new FitConfig(0.005, 0.0035, 0.082, 10, 3, 5, 1e-3, 0.10, 6, 0.02, 2);

    /** Quotes inside this band of log-moneyness count towards the ATM check. */
    public static final double ATM_BAND = 0.05;

    // Thin products (m16, d_build.THIN_*): a product whose usual median spread
    // is wider than medSpCap0 would never pass the absolute caps, so its gate is
    // made relative to its own history and its point counts are relaxed.
    /** A thin product's caps are this multiple of its reference spread. */
    public static final double THIN_REL = 2.0;
    /** Frames of spread history needed before the reference spread is trusted. */
    public static final int THIN_MIN_HIST = 20;
    public static final int THIN_NORM_N_LIQ = 4;
    public static final int THIN_NORM_SIDE = 1;
    public static final int THIN_NORM_N_ATM = 2;
    public static final int THIN_GATE_N = 6;
    public static final int THIN_MIN_SIDE = 1;

    /** {@code sqrt(tau0/tau)}: how much wider an IV spread is at {@code tau} than at tau0. */
    public double spreadScale(double tau) {
        return Math.sqrt(tau0 / Math.max(tau, 1e-6));
    }

    /** True when the product's reference spread marks it as thin; NaN means no reference yet. */
    public boolean thin(double spreadRef) {
        return Double.isFinite(spreadRef) && spreadRef > medSpCap0;
    }
    /** A fit needs more in-domain points than spline coefficients, plus two. */
    public int gateN() {
        return nb + 2;
    }

    /** IV spread below which one quote is liquid, widened as expiry approaches. */
    public double spreadCap(double tau, double spreadRef) {
        double base = thin(spreadRef) ? Math.max(spreadCap0, THIN_REL * spreadRef) : spreadCap0;
        return base * spreadScale(tau);
    }

    /** Cap on the frame's median IV spread, widened as expiry approaches. */
    public double medSpCap(double tau, double spreadRef) {
        double base = thin(spreadRef) ? Math.max(medSpCap0, THIN_REL * spreadRef) : medSpCap0;
        return base * spreadScale(tau);
    }
}
