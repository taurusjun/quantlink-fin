package com.quantlink.fin.runtime.panel.center;

import java.util.Arrays;

/**
 * A manual centre adjustment as the centre service publishes it (docs/architecture/33 §5):
 * IV offsets at strikes, linear in ln(K) between them and flat beyond the outermost.
 *
 * <p>Held by strike, not by moneyness, so it stays where the trader put it when the futures
 * move, and read at the contract's own strike, so a one-strike offset is exact there however
 * the centre's grid falls (the grid is 0.25% wide; strikes can be closer than two steps).</p>
 *
 * @param strikes ascending, positive
 * @param offsets the IV offset at each strike, as a decimal (0.005 = 0.5 vol point)
 */
public record StrikeOffsets(double[] strikes, double[] offsets) {
    public static final StrikeOffsets NONE = new StrikeOffsets(new double[0], new double[0]);

    public StrikeOffsets {
        if (strikes.length != offsets.length) throw new IllegalArgumentException("one offset per strike");
        for (int i = 0; i < strikes.length; i++) {
            if (!(strikes[i] > 0) || (i > 0 && !(strikes[i] > strikes[i - 1]))) {
                throw new IllegalArgumentException("strikes must be positive and ascending");
            }
            if (!Double.isFinite(offsets[i])) throw new IllegalArgumentException("offsets must be finite");
        }
        strikes = strikes.clone();
        offsets = offsets.clone();
    }

    public boolean isEmpty() {
        for (double offset : offsets) {
            if (offset != 0) return false;
        }
        return true;
    }

    /** The offset at {@code strike}. */
    public double at(double strike) {
        int n = strikes.length;
        if (n == 0) return 0;
        if (strike <= strikes[0]) return offsets[0];
        if (strike >= strikes[n - 1]) return offsets[n - 1];
        int hi = Arrays.binarySearch(strikes, strike);
        if (hi >= 0) return offsets[hi];
        hi = -hi - 1;
        double lo = Math.log(strikes[hi - 1]);
        double w = (Math.log(strike) - lo) / (Math.log(strikes[hi]) - lo);
        return offsets[hi - 1] + w * (offsets[hi] - offsets[hi - 1]);
    }

    @Override
    public double[] strikes() {
        return strikes.clone();
    }

    @Override
    public double[] offsets() {
        return offsets.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof StrikeOffsets that && Arrays.equals(strikes, that.strikes)
            && Arrays.equals(offsets, that.offsets);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(strikes) + Arrays.hashCode(offsets);
    }

    @Override
    public String toString() {
        return "StrikeOffsets" + Arrays.toString(strikes) + "=" + Arrays.toString(offsets);
    }
}
