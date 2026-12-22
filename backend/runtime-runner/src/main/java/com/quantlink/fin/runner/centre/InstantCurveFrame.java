package com.quantlink.fin.runner.centre;

import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

/**
 * One chain's single-frame (instant C) curve as the centre service publishes it: on every
 * refit, and at least every few seconds so a reader can tell a quiet market from a dead
 * service (docs/architecture/33 §4.5). The strategy marks its options with it.
 *
 * @param fittedAt when the curve was fitted, epoch ms; 0 before the first fit
 * @param tau      years the vols were solved with: prices from this curve use the same
 * @param rate     rate the vols were solved with
 * @param iv       vol on {@link SurfaceCenter#KGRID}, empty when the last fit gave no curve
 */
public record InstantCurveFrame(String chainId, long seq, long publishedAt, long fittedAt,
                                double forward, double tau, double rate, double[] iv) {
    public InstantCurveFrame {
        if (chainId == null || chainId.isBlank()) throw new IllegalArgumentException("chainId is required");
        if (iv.length != 0 && iv.length != SurfaceCenter.KGRID.length) {
            throw new IllegalArgumentException("curve of " + iv.length + " points, expected "
                + SurfaceCenter.KGRID.length);
        }
    }

    public boolean hasCurve() {
        return iv.length > 0;
    }
}
