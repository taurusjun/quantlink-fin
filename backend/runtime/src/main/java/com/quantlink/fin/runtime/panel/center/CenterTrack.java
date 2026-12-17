package com.quantlink.fin.runtime.panel.center;

import com.quantlink.fin.runtime.panel.fit.FitConfig;
import com.quantlink.fin.runtime.panel.fit.InstantCurve;
import com.quantlink.fin.runtime.panel.fit.SmilePoint;
import com.quantlink.fin.runtime.panel.fit.SviFit;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * One contract month's centre, end to end: the research's three stages
 * chained on the same 60 s grid.
 *
 * <ol>
 *   <li>B1: the SVI skeleton, warm-started from the last frame that converged;</li>
 *   <li>B2: the instant curve, gated with the product's causal spread history
 *       (the median of every earlier frame's {@code medianSpread/spreadScale},
 *       used once {@link FitConfig#THIN_MIN_HIST} frames exist);</li>
 *   <li>B34: the centre EMA and the band calibration ({@link SurfaceCenter}).</li>
 * </ol>
 *
 * <p>The warm start and the spread history are the track's own: the display
 * fit the panel runs every few seconds reads the spread reference but never
 * moves it, so the centre sees exactly one frame per grid minute, as in the
 * research.</p>
 */
public final class CenterTrack {
    private final String product;
    private final SurfaceCenter center;
    private final List<Double> spreads = new ArrayList<>();
    private double[] sortedSpreads = new double[0];
    private SviFit.Svi previous;

    /** Everything that has to survive a restart. */
    public record State(String product, SviFit.Svi previous, List<Double> spreads,
                        SurfaceCenter.State center) {
    }

    /** One grid frame's result: the fit it produced and what the centre now shows. */
    public record Outcome(InstantCurve.Result fit, SurfaceCenter.View view) {
    }

    /**
     * @throws IllegalArgumentException when the research has no sessions or no
     *         IV prior for the product, so there is no calibrated centre for it
     */
    public CenterTrack(String product, IvPrior prior) {
        this.product = product;
        this.center = new SurfaceCenter(ProductSessions.of(product), prior.sigmaIv(product));
    }

    public String product() {
        return product;
    }

    public SurfaceCenter center() {
        return center;
    }

    /** True when {@code local} is a frame of the product's grid: inside one of its sessions. */
    public boolean inSession(LocalDateTime local) {
        return center.sessions().inSession(local);
    }

    /** The thin-gate reference spread, NaN until enough frames were seen. */
    public double spreadRef() {
        if (spreads.size() < FitConfig.THIN_MIN_HIST) return Double.NaN;
        int n = sortedSpreads.length;
        int mid = n / 2;
        return n % 2 == 0 ? 0.5 * (sortedSpreads[mid - 1] + sortedSpreads[mid]) : sortedSpreads[mid];
    }

    /**
     * Runs one grid frame.
     *
     * @param points the frame's classified points, null when the frame has no
     *               data (no fresh futures mid, or no option quote yet)
     */
    public Outcome frame(LocalDateTime local, long atMs, LocalDate tradingDay, int dayOrdinal,
                         double tau, double forward, List<SmilePoint> points) {
        InstantCurve.Result fit = null;
        if (points != null) {
            fit = InstantCurve.of(points, tau, previous, spreadRef());
            if (Double.isFinite(fit.medianSpread()) && fit.spreadScale() > 0) {
                addSpread(fit.medianSpread() / fit.spreadScale());
            }
            if (fit.fitted() && fit.skeleton() != null) previous = fit.skeleton();
        }
        SurfaceCenter.View view = center.step(new SurfaceCenter.Frame(local, atMs, tradingDay,
            dayOrdinal, tau, points == null ? Double.NaN : forward, fit));
        return new Outcome(fit, view);
    }

    private void addSpread(double value) {
        spreads.add(value);
        int at = Arrays.binarySearch(sortedSpreads, value);
        if (at < 0) at = -at - 1;
        double[] next = new double[sortedSpreads.length + 1];
        System.arraycopy(sortedSpreads, 0, next, 0, at);
        next[at] = value;
        System.arraycopy(sortedSpreads, at, next, at + 1, sortedSpreads.length - at);
        sortedSpreads = next;
    }

    public State state() {
        return new State(product, previous, List.copyOf(spreads), center.state());
    }

    /** Restores a persisted track; the centre part may be dropped, see {@link SurfaceCenter#restore}. */
    public boolean restore(State state, ToIntFunction<LocalDate> ordinalOf) {
        if (state == null || !product.equals(state.product())) return false;
        previous = state.previous();
        spreads.clear();
        spreads.addAll(state.spreads());
        sortedSpreads = new double[spreads.size()];
        for (int i = 0; i < sortedSpreads.length; i++) sortedSpreads[i] = spreads.get(i);
        Arrays.sort(sortedSpreads);
        return center.restore(state.center(), ordinalOf);
    }
}
