package com.quantlink.fin.runtime.panel.center;

/**
 * One calibration of the band, held for a five-minute block.
 *
 * @param z    coverage multiplier
 * @param sLag per-bucket sigma of the centre's lag behind the instant curve, reference-tau space
 * @param sLoo per-bucket sigma of the leave-one-out error, reference-tau space
 */
public record BandProfile(double z, double[] sLag, double[] sLoo) {
}
