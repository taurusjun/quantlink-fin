package com.quantlink.fin.runner.centre;

import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

/**
 * One chain's quote centre as the centre service publishes it once a minute
 * (docs/architecture/33 §4.2). Every reader takes the centre from here; only
 * the centre service computes it.
 *
 * @param view       the centre and its band calibration, null while {@code status} is
 *                   {@link Status#UNSUPPORTED} or {@link Status#SEEDING}
 * @param centerRaw  the fitted centre before manual adjustments, on {@link SurfaceCenter#KGRID};
 *                   null without a view
 * @param spreadRef  the thin-gate reference spread, NaN until enough frames exist
 * @param error      why there is no centre for an {@link Status#UNSUPPORTED} chain, empty otherwise
 */
public record CentreFrame(String chainId, String product, String scheme, Status status, long seq,
                          long publishedAt, SurfaceCenter.View view, double[] centerRaw, long adjustRevision,
                          double halfLifeS, double floorLag, double floorLoo, double spreadRef,
                          double optionTick, String error) {

    /** The algorithm every reader expects; a frame of another scheme is refused. */
    public static final String SCHEME = "scheme-d-center-m17";

    public enum Status {
        /** the research has no sessions or IV prior for the product, or the chain has no option tick */
        UNSUPPORTED,
        /** no frame has converged yet */
        SEEDING,
        /** seeded less than four trading days ago: shown, never traded on */
        WARMING,
        /** tradable */
        READY
    }

    public CentreFrame {
        if (chainId == null || chainId.isBlank()) throw new IllegalArgumentException("chainId is required");
        if (status == null) throw new IllegalArgumentException("status is required");
        if ((view == null) != (status == Status.UNSUPPORTED || status == Status.SEEDING)) {
            throw new IllegalArgumentException("a " + status + " frame " + (view == null ? "needs" : "has no") + " view");
        }
        if (error == null) error = "";
        if (product == null) product = "";
    }

    /** Status of a centre that has a view: READY once warm. */
    public static Status statusOf(SurfaceCenter.View view) {
        return view == null ? Status.SEEDING : view.warm() ? Status.READY : Status.WARMING;
    }
}
