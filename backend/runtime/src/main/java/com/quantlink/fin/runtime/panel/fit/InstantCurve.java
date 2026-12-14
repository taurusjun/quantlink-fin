package com.quantlink.fin.runtime.panel.fit;

import java.util.List;

/**
 * One frame of the instant-C curve: the SVI skeleton, the spline residual on
 * top of it, and the gate that decides whether the residual may be applied.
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
 * <p>The gate is one predicate reused twice by the caller: a frame that is not
 * normal must not seed or update the centre EMA either, or a sparse night
 * frame contaminates the smoothed surface for the rest of the session.</p>
 */
public final class InstantCurve {
    /** Below this many classified points a frame is not worth fitting at all. */
    static final int MIN_POINTS = 4;

    private InstantCurve() {
    }

    /**
     * @param conforming  true when the residual was applied (a normal frame)
     * @param alpha       shrink factor applied to the residual, 1 = as fitted
     * @param skeleton    fitted SVI, null when the fit had too few points
     * @param raw         skeleton vol on {@link #ks()}, null when no fit
     * @param instant     instant vol on {@link #ks()}; equals {@code raw} when
     *                    the residual was not applied
     * @param coefficients spline coefficients, null when not applied
     * @param marketKs    log-moneyness of every market point in the frame
     * @param marketIvs   mid vol of every market point
     * @param marketHalfSpreads half of each market point's IV spread
     */
    public record Result(boolean fitted, boolean gatedOut, double alpha,
                         int pointsInDomain, int pointsAtm, boolean normal,
                         int liquidPoints, int liquidLeft, int liquidRight,
                         double medianSpread, double medianSpreadCap,
                         SviFit.Svi skeleton, double[] ks, double[] raw, double[] instant,
                         double[] coefficients, double[] marketKs, double[] marketIvs,
                         double[] marketHalfSpreads) {
    }

    /** Fits one already classified frame. */
    public static Result of(List<SmilePoint> points, double tau, SviFit.Svi previous) {
        FitConfig config = FitConfig.DEFAULT;
        double[] kg = CResidual.kgrid();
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
        marketKs = java.util.Arrays.copyOf(marketKs, marketCount);
        marketIvs = java.util.Arrays.copyOf(marketIvs, marketCount);
        marketHalfSpreads = java.util.Arrays.copyOf(marketHalfSpreads, marketCount);

        if (points.size() < MIN_POINTS) {
            return empty(false, 0, 0, 0, 0, 0, Double.NaN, Double.NaN,
                kg, marketKs, marketIvs, marketHalfSpreads);
        }

        SviFit.Svi skeleton = SviFit.fit(points, tau, previous);
        if (skeleton == null) {
            return empty(false, 0, 0, 0, 0, 0, Double.NaN, Double.NaN,
                kg, marketKs, marketIvs, marketHalfSpreads);
        }

        double[] raw = new double[kg.length];
        double[] rawVariance = new double[kg.length];
        for (int i = 0; i < kg.length; i++) {
            rawVariance[i] = Math.max(skeleton.w(kg[i]), 1e-12);
            raw[i] = Math.sqrt(rawVariance[i] / tau);
        }
        if (marketCount == 0) {
            return new Result(true, true, 1.0, 0, 0, false, 0, 0, 0, Double.NaN, Double.NaN,
                skeleton, kg, raw, raw.clone(), null, marketKs, marketIvs, marketHalfSpreads);
        }

        double[] spread = new double[marketCount];
        for (int i = 0; i < marketCount; i++) spread[i] = 2.0 * marketHalfSpreads[i];
        double spreadCap = config.spreadCap(tau);
        double medianCap = config.medSpCap(tau);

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
        double medianSpread = Num.median(spread);

        boolean normal = liquid >= config.normNLiquidity()
            && liquidLeft >= config.normSide()
            && liquidRight >= config.normSide()
            && atm >= config.normNAtm()
            && medianSpread <= medianCap;
        boolean technical = inDomain >= config.gateN()
            && left >= config.minSide()
            && right >= config.minSide();

        double[] coefficients = null;
        if (technical && normal) {
            double[] skeletonAtMarket = new double[marketCount];
            for (int i = 0; i < marketCount; i++) skeletonAtMarket[i] = skeleton.w(marketKs[i]);
            coefficients = CResidual.fit(skeletonAtMarket, marketKs, marketIvs, tau, config)
                .coefficients();
        }
        if (coefficients == null) {
            return new Result(true, true, 1.0, inDomain, atm, normal, liquid, liquidLeft,
                liquidRight, medianSpread, medianCap, skeleton, kg, raw, raw.clone(), null,
                marketKs, marketIvs, marketHalfSpreads);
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
            liquidRight, medianSpread, medianCap, skeleton, kg, raw, instant, coefficients,
            marketKs, marketIvs, marketHalfSpreads);
    }

    private static Result empty(boolean fitted, int inDomain, int atm, int liquid,
                                int liquidLeft, int liquidRight, double medianSpread,
                                double medianCap, double[] kg, double[] marketKs,
                                double[] marketIvs, double[] marketHalfSpreads) {
        return new Result(fitted, true, 1.0, inDomain, atm, false, liquid, liquidLeft,
            liquidRight, medianSpread, medianCap, null, kg, null, null, null,
            marketKs, marketIvs, marketHalfSpreads);
    }
}
