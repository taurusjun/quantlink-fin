package com.quantlink.fin.runtime.panel.fit;

import com.quantlink.fin.runtime.option.OptionPricing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the points the smile fit consumes: solve an IV for each side of each
 * quote, merge the call and the put of one strike, then classify by spread.
 *
 * <p>A port of {@code frame_points_rowF} + {@code merge_cp} + {@code classify}.
 * The merge is what makes the fit usable: call and put of the same strike say
 * the same thing about volatility, so intersecting their bid/ask IV ranges is a
 * much tighter statement than either alone. When the ranges do not overlap the
 * quotes disagree, and the point is demoted to a one-sided constraint instead
 * of contributing a fabricated midpoint.</p>
 */
public final class SmilePoints {
    /** Strikes outside this band of K/F are not fitted at all. */
    static final double K_LO = 0.85;
    static final double K_HI = 1.15;
    /** A liquidity point is at least this wide, in vol, to reach a one-sided constraint. */
    static final double SINGLE_SPREAD_CAP = 0.20;
    /** Beyond this K/F the options are deep enough in the money to keep C and P apart. */
    static final double DEEP_KF = 0.75;
    /** Vol beyond this is a quote artefact, not a market. */
    static final double VOL_CAP = 3.0;
    /**
     * How far apart the call and put ranges may sit and still count as agreeing.
     *
     * <p>When one side's bid and the other's ask are the same vol — the usual
     * case for a consistent market — the overlap is zero up to the solver's own
     * noise, and whether {@code ask > bid} holds is decided by the last few
     * bits. A real disagreement is orders of magnitude wider, so a tolerance
     * only rescues the coincidence without merging quotes that actually
     * contradict each other.</p>
     */
    static final double MERGE_TOLERANCE = 1e-6;

    private SmilePoints() {
    }

    /**
     * One quote to feed in: the side, the strike, the best prices and the
     * forward that quote was priced against.
     *
     * <p>The forward travels with the quote rather than being passed once for
     * the whole frame because a stale option quote priced against a forward
     * that has since moved solves to a distorted vol. The reference does the
     * same ({@code frame_points_rowF}).</p>
     */
    public record RawQuote(boolean call, double strike, double bid, double ask, double forward) {
    }

    /**
     * One quote with its vols already solved by the caller.
     *
     * <p>The panel solves bid and ask vols once, for the table and the scatter,
     * and the curve must pass through exactly those points. Re-solving them
     * here would let a second solver disagree with the numbers on screen, so
     * this form takes the vols as given.</p>
     */
    public record VolQuote(boolean call, double strike, double bidVol, double askVol,
                           double forward) {
    }

    /** Solves, merges and classifies in one pass. */
    public static List<SmilePoint> build(List<RawQuote> quotes, double tau,
                                         double frameForward, FitConfig config) {
        List<VolQuote> solved = new ArrayList<>(quotes.size());
        for (RawQuote quote : quotes) {
            if (!(quote.forward() > 0) || !(quote.strike() > 0) || !(tau > 0)) continue;
            double kf = quote.strike() / quote.forward();
            if (!(kf >= K_LO && kf <= K_HI)) continue;
            double bidVol = vol(quote.bid(), quote, tau);
            double askVol = vol(quote.ask(), quote, tau);
            if (Double.isNaN(bidVol) && Double.isNaN(askVol)) continue;
            solved.add(new VolQuote(quote.call(), quote.strike(), bidVol, askVol, quote.forward()));
        }
        return fromVols(solved, tau, frameForward, config);
    }

    /** Merges and classifies quotes whose vols are already known. */
    public static List<SmilePoint> fromVols(List<VolQuote> quotes, double tau,
                                            double frameForward, FitConfig config) {
        List<Raw> raw = new ArrayList<>(quotes.size());
        for (VolQuote quote : quotes) {
            if (!(quote.forward() > 0) || !(quote.strike() > 0) || !(tau > 0)) continue;
            double kf = quote.strike() / quote.forward();
            if (!(kf >= K_LO && kf <= K_HI)) continue;
            if (Double.isNaN(quote.bidVol()) && Double.isNaN(quote.askVol())) continue;
            raw.add(new Raw(quote.call(), quote.strike(), Math.log(kf) / Math.sqrt(tau),
                quote.bidVol(), quote.askVol()));
        }
        return classify(merge(raw, frameForward), config);
    }

    /**
     * The IV of one premium, or NaN when no vol in the sane range prices it.
     *
     * <p>Solved with a zero rate, as the reference does: the fit works on
     * forward IVs, where the discount factor cancels, and the panel's own
     * display vols use the configured rate separately.</p>
     */
    private static double vol(double premium, RawQuote quote, double tau) {
        if (!(premium > 0)) return Double.NaN;
        double solved = OptionPricing.impliedVol(premium, quote.forward(), quote.strike(), tau, 0.0,
            quote.call());
        if (Double.isNaN(solved) || !(solved > 0) || !(solved < VOL_CAP)) return Double.NaN;
        return solved;
    }

    private record Raw(boolean call, double strike, double x, double bidVol, double askVol) {
    }

    /** Merges the call and the put of one strike, keyed by the rounded strike. */
    private static List<SmilePoint> merge(List<Raw> rows, double forward) {
        //期权行权价是整数，但 tick 里带浮点尾差；按整数分组，否则同一个 K 出两个点
        Map<Long, List<Raw>> byStrike = new LinkedHashMap<>();
        for (Raw row : rows) {
            byStrike.computeIfAbsent(Math.round(row.strike()), k -> new ArrayList<>()).add(row);
        }

        List<SmilePoint> out = new ArrayList<>(byStrike.size());
        for (Map.Entry<Long, List<Raw>> entry : byStrike.entrySet()) {
            double strike = entry.getKey();
            List<Raw> group = entry.getValue();
            boolean hasCall = group.stream().anyMatch(r -> r.call() && !Double.isNaN(r.bidVol()));
            boolean hasPut = group.stream().anyMatch(r -> !r.call() && !Double.isNaN(r.bidVol()));
            List<Raw> both = group.stream()
                .filter(r -> !Double.isNaN(r.bidVol()) && !Double.isNaN(r.askVol()))
                .toList();
            if (both.isEmpty()) {
                for (Raw row : group) {
                    boolean hasLower = !Double.isNaN(row.bidVol());
                    boolean hasUpper = !Double.isNaN(row.askVol());
                    if (!hasLower && !hasUpper) continue;
                    out.add(SmilePoint.single(strike, row.x(), row.bidVol(), row.askVol(), row.call()));
                }
                continue;
            }

            double kf = forward > 0 ? strike / forward : 1.0;
            boolean deepItm = kf < DEEP_KF || kf > (2.0 - DEEP_KF);
            if (deepItm || !(hasCall && hasPut)) {
                // 美式/深度实值时提前行权溢价让 C 与 P 的 IV 不再同一件事
                for (Raw row : both) {
                    out.add(SmilePoint.both(strike, row.x(),
                        0.5 * (row.bidVol() + row.askVol()),
                        Math.max(row.askVol() - row.bidVol(), 1e-6), row.call()));
                }
                continue;
            }

            double bid = Double.NEGATIVE_INFINITY;
            double ask = Double.POSITIVE_INFINITY;
            for (Raw row : both) {
                bid = Math.max(bid, row.bidVol());
                ask = Math.min(ask, row.askVol());
            }
            if (ask >= bid - MERGE_TOLERANCE) {
                // The merged point belongs to neither side in particular; the
                // reference leaves it at the default (call) and only takes x
                // from the first row of the group.
                out.add(SmilePoint.both(strike, both.get(0).x(), 0.5 * (bid + ask),
                    Math.max(ask - bid, 0.0), true));
                continue;
            }
            // 区间不交叠：至少一侧报价已失真，只保留单边约束，不进加权拟合
            for (Raw row : both) {
                if (row.askVol() - row.bidVol() <= SINGLE_SPREAD_CAP) {
                    out.add(SmilePoint.single(strike, row.x(), row.bidVol(), row.askVol(), row.call()));
                }
            }
        }
        return out;
    }

    /**
     * Drops quotes whose vol is implausible for this frame and assigns the
     * regression weight: inverse spread squared, capped relative to the frame's
     * median spread.
     *
     * <p>The absolute cap only lowers a weight, it never removes a point. The
     * research measured that turning it into a hard threshold froze half the
     * frames, while the purely relative rule froze none.</p>
     */
    private static List<SmilePoint> classify(List<SmilePoint> points, FitConfig config) {
        List<SmilePoint> both = points.stream()
            .filter(p -> p.kind() == SmilePoint.Kind.BOTH && !Double.isNaN(p.iv()))
            .toList();
        if (both.size() < 2) return List.of();

        double[] spreads = both.stream().mapToDouble(SmilePoint::spreadIv).toArray();
        double median = Num.median(spreads);
        double aCut = 2.0 * median;
        double weightCap = 4.0 / Math.max(median, 1e-9) / Math.max(median, 1e-9);

        double[] ivs = both.stream().mapToDouble(SmilePoint::iv).toArray();
        double medianIv = Num.median(ivs);
        double ivLo = 0.4 * medianIv;
        double ivHi = 2.0 * medianIv;

        List<SmilePoint> selected = new ArrayList<>(points.size());
        for (SmilePoint point : points) {
            if (point.kind() == SmilePoint.Kind.SINGLE) {
                if (!Double.isNaN(point.lower()) || !Double.isNaN(point.upper())) {
                    selected.add(point);
                }
                continue;
            }
            if (Double.isNaN(point.iv()) || point.iv() < ivLo || point.iv() > ivHi) continue;
            if (!Double.isNaN(point.spreadIv()) && point.spreadIv() > 0.05) continue;

            double weight = point.spreadIv() <= aCut
                ? Math.min(1.0 / Math.max(point.spreadIv(), 1e-9)
                           / Math.max(point.spreadIv(), 1e-9), weightCap)
                : weightCap;
            point.cls(point.spreadIv() <= aCut ? 'A' : 'B');
            point.weight(weight);
            selected.add(point);
        }
        return selected;
    }
}
