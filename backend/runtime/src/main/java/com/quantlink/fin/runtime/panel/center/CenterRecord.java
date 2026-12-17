package com.quantlink.fin.runtime.panel.center;

import java.time.LocalDate;

/**
 * The calibration sample of one normal frame: for every market point that
 * constrained that frame's residual, where it sits and how far the curves and
 * the mid were from the centre.
 *
 * @param tradingDay the frame's trading day
 * @param atMs       the frame's grid time, epoch milliseconds
 * @param tau        the frame's horizon, years
 * @param x          {@code ln(K/F)/sqrt(tau)}
 * @param d          instant curve minus centre, vol
 * @param loo        leave-one-out vol error of the residual fit
 * @param m          market mid minus centre, vol
 */
public record CenterRecord(LocalDate tradingDay, long atMs, double tau,
                           double[] x, double[] d, double[] loo, double[] m) {
}
