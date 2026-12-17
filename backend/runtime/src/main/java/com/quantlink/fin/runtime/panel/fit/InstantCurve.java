package com.quantlink.fin.runtime.panel.fit;

import java.util.Arrays;
import java.util.List;

/**
 * One frame of the instant-C curve: the SVI skeleton, the spline residual on
 * top of it, and the gate that decides whether the residual may be applied.
 * Port of the research's {@code scripts/d_build.py::fit_b1 + b2_residual}.
 *
 * <pre>
 *   skeleton   w = SVI(k)                      always, when the fit converged
 *   instant    w = SVI(k) + alpha * residual   only on a normal frame
 *   normal     unless the quotes are liquid enough and dense enough
 * </pre>
 *
 * <p>The two-curve split the panel draws is exactly this: {@code sRaw} is the
 * skeleton, {@code sInst} is what a single frame supports. On a frame that
 * fails the gate there is no residual — the instant curve falls back to
 * {@code sRaw} and {@code residualOff} says so.</p>
 *
 * <p>The gate's caps are relative for a thin product: the caller passes the
 * median of the product's past {@code medianSpread / spreadScale}
 * ({@code spreadRef}), and a product whose reference is wider than the
 * absolute median cap gets caps proportional to its own spread and relaxed
 * point counts. NaN means no reference yet; the absolute caps apply.</p>
 *
 * <p>On a frame whose residual was fitted the result also carries, for every
 * in-domain market point, its leave-one-out vol error: the centre's band is
 * calibrated from those, not from the in-sample residual that the spline
 * absorbs by construction.</p>
 */
public final class InstantCurve {
    /** Below this many classified points a frame is not worth fitting at all. */
    static final int MIN_POINTS = 4;

    private InstantCurve() {
    }

    /**
     * @param fitted       true when the SVI parameters are finite
     * @param alpha        shrink factor applied to the residual, 1 = as fitted
     * @param thin         true when the thin-product gate applied
     * @param spreadScale  {@code sqrt(tau0/tau)}, NaN when the frame had no market point
     * @param skeleton     fitted SVI, null when the fit had too few points
     * @param raw          skeleton vol on {@link #ks()}, null when no fit
     * @param instant      instant vol on {@link #ks()}; equals {@code raw} when
     *                     the residual was not applied
     * @param coefficients spline coefficients, null when not applied
     * @param marketKs     log-moneyness of every market point in the frame
     * @param marketIvs    mid vol of every market point
     * @param marketHalfSpreads half of each market point's IV spread
     * @param domainKs     log-moneyness of the points that constrained the
     *                     residual, empty when it was not fitted
     * @param domainIvs    their mid vols
     * @param domainLoo    their leave-one-out vol errors
     */
    public record Result(boolean fitted, boolean gatedOut, double alpha,
                         int pointsInDomain, int pointsAtm, boolean normal,
                         int liquidPoints, int liquidLeft, int liquidRight,
                         double medianSpread, double medianSpreadCap, boolean thin,
                         double spreadScale,
                         SviFit.Svi skeleton, double[] ks, double[] raw, double[] instant,
                         double[] coefficients, double[] marketKs, double[] marketIvs,
                         double[] marketHalfSpreads,
                         double[] domainKs, double[] domainIvs, double[] domainLoo) {
        /** True when the SVI fit gave a curve; the centre EMA moves only on such frames. */
        public boolean valid() {
            return fitted && raw != null;
        }
    }

    /**
     * Fits one already classified frame.
     *
     * @param spreadRef the product's reference spread for the thin gate, NaN for none
     */
    public static Result of(List<SmilePoint> points, double tau, SviFit.Svi previous,
                            double spreadRef) {
        FitConfig config = FitConfig.DEFAULT;
        double[] kg = CResidual.kgrid();
        double[] none = new double[0];
        if (points.size() < MIN_POINTS) {
            return new Result(false, true, 1.0, 0, 0, false, 0, 0, 0, Double.NaN, Double.NaN,
                false, Double.NaN, null, kg, null, null, null, none, none, none, none, none, none);
        }

        double[] marketKs = new double[points.size()];
        double[] marketIvs = new double[points.size()];
        double[] marketHalfSpreads = new double[points.size()];
        int marketCount = 0;
        for (SmilePoint point : points) {
            if (Double.isNaN(point.iv())) continue;
            marketKs[marketCount] = point.x() * Math.sqrt(tau);
            marketIvs[marketCount] = point.iv();
            marketHalfSpreads[marketCount] = 0.5 * point.spreadIv();
            marketCount++;
        }
        marketKs = Arrays.copyOf(marketKs, marketCount);
        marketIvs = Arrays.copyOf(marketIvs, marketCount);
        marketHalfSpreads = Arrays.copyOf(marketHalfSpreads, marketCount);
        double[] spread = new double[marketCount];
        for (int i = 0; i < marketCount; i++) spread[i] = 2.0 * marketHalfSpreads[i];
        // the spread statistics exist whether or not the fit converges: the
        // product's spread history is fed from every frame with market points
        double medianSpread = marketCount == 0 ? Double.NaN : Num.median(spread);
        double spreadScale = marketCount == 0 ? Double.NaN : config.spreadScale(tau);

        SviFit.Svi skeleton = SviFit.fit(points, tau, previous);
        if (skeleton == null) {
            return new Result(false, true, 1.0, 0, 0, false, 0, 0, 0, medianSpread, Double.NaN,
                false, spreadScale, null, kg, null, null, null,
                marketKs, marketIvs, marketHalfSpreads, none, none, none);
        }

        double[] raw = new double[kg.length];
        double[] rawVariance = new double[kg.length];
        for (int i = 0; i < kg.length; i++) {
            rawVariance[i] = Math.max(skeleton.w(kg[i]), 1e-12);
            raw[i] = Math.sqrt(rawVariance[i] / tau);
        }
        if (marketCount == 0) {
            return new Result(true, true, 1.0, 0, 0, false, 0, 0, 0, Double.NaN, Double.NaN,
                false, Double.NaN, skeleton, kg, raw, raw.clone(), null,
                marketKs, marketIvs, marketHalfSpreads, none, none, none);
        }

        boolean thin = config.thin(spreadRef);
        double spreadCap = config.spreadCap(tau, spreadRef);
        double medianCap = config.medSpCap(tau, spreadRef);
        int minLiquid = thin ? FitConfig.THIN_NORM_N_LIQ : config.normNLiquidity();
        int minLiquidSide = thin ? FitConfig.THIN_NORM_SIDE : config.normSide();
        int minAtm = thin ? FitConfig.THIN_NORM_N_ATM : config.normNAtm();
        int gateN = thin ? FitConfig.THIN_GATE_N : config.gateN();
        int gateSide = thin ? FitConfig.THIN_MIN_SIDE : config.minSide();

        int liquid = 0;
        int liquidLeft = 0;
        int liquidRight = 0;
        int inDomain = 0;
        int atm = 0;
        int left = 0;
        int right = 0;
        for (int i = 0; i < marketCount; i++) {
            boolean isLiquid = spread[i] <= spreadCap;
            if (isLiquid) {
                liquid++;
                if (marketKs[i] < 0) liquidLeft++;
                if (marketKs[i] > 0) liquidRight++;
            }
            if (Math.abs(marketKs[i]) <= config.dom()) {
                inDomain++;
                if (marketKs[i] < 0) left++;
                if (marketKs[i] > 0) right++;
            }
            if (Math.abs(marketKs[i]) <= FitConfig.ATM_BAND) atm++;
        }

        boolean normal = liquid >= minLiquid
            && liquidLeft >= minLiquidSide
            && liquidRight >= minLiquidSide
            && atm >= minAtm
            && medianSpread <= medianCap;
        boolean technical = inDomain >= gateN && left >= gateSide && right >= gateSide;

        CResidual.Fit residual = null;
        if (technical && normal) {
            double[] skeletonAtMarket = new double[marketCount];
            for (int i = 0; i < marketCount; i++) skeletonAtMarket[i] = skeleton.w(marketKs[i]);
            residual = CResidual.fit(skeletonAtMarket, marketKs, marketIvs, tau, config);
        }
        if (residual == null || residual.coefficients() == null) {
            return new Result(true, true, 1.0, inDomain, atm, normal, liquid, liquidLeft,
                liquidRight, medianSpread, medianCap, thin, spreadScale, skeleton, kg, raw,
                raw.clone(), null, marketKs, marketIvs, marketHalfSpreads, none, none, none);
        }
        double[] coefficients = residual.coefficients();
        int[] index = residual.index();
        double[] domainKs = new double[index.length];
        double[] domainIvs = new double[index.length];
        for (int i = 0; i < index.length; i++) {
            domainKs[i] = marketKs[index[i]];
            domainIvs[i] = marketIvs[index[i]];
        }

        double[] kchk = CResidual.kcheck();
        double spacing = (Math.log(1.20) - Math.log(0.80)) / (kchk.length - 1);
        double[] skeletonCheck = new double[kchk.length];
        boolean[] domain = new boolean[kchk.length];
        for (int i = 0; i < kchk.length; i++) {
            skeletonCheck[i] = Math.max(skeleton.w(kchk[i]), 1e-12);
            domain[i] = Math.abs(kchk[i]) <= config.dom();
        }
        double alpha = CResidual.shrink(kchk, skeletonCheck, coefficients, domain, config, spacing);

        double[] delta = CResidual.delta(kg, coefficients, config.dom(), config.nb(), 3,
            CResidual.knots(config.nb(), 3));
        double[] instant = new double[kg.length];
        for (int i = 0; i < kg.length; i++) {
            double cap = config.clipIv() * 2.0 * Math.sqrt(rawVariance[i] * tau);
            double clipped = Num.clip(alpha * delta[i], -cap, cap);
            instant[i] = Math.sqrt(Math.max(rawVariance[i] + clipped, 1e-12) / tau);
        }
        return new Result(true, false, alpha, inDomain, atm, normal, liquid, liquidLeft,
            liquidRight, medianSpread, medianCap, thin, spreadScale, skeleton, kg, raw, instant,
            coefficients, marketKs, marketIvs, marketHalfSpreads,
            domainKs, domainIvs, residual.loo());
    }
}
