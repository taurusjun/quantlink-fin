package com.quantlink.fin.runner.volrev;

import java.util.List;

/**
 * The stress test of one chain's position (docs/architecture/33 §8): the position valued on a
 * shifted instant C curve minus its value on the current one. The strategy computes it, because it
 * owns the positions; the control plane only forwards the request and the result.
 */
final class StressTest {
    /** Log-moneyness one unit of skew or curvature is quoted at, as for the centre adjustment. */
    static final double SLOPE_UNIT = 0.10;
    /** A stressed vol never goes below one vol point: a large negative shift is floored, and marked. */
    static final double MIN_IV = 0.01;

    private StressTest() {
    }

    /**
     * @param forwardPct   futures move, percent
     * @param atm          vol points added at the money
     * @param skew         vol points per {@link #SLOPE_UNIT} of ln(K/F)
     * @param curvature    vol points per squared {@link #SLOPE_UNIT}
     * @param stickyStrike true: each strike keeps its vol when the futures move; false: the curve
     *                     moves with the futures
     */
    record Request(String requestId, String chainId, double forwardPct, double atm, double skew,
                   double curvature, boolean stickyStrike) {
        Request {
            if (!(Math.abs(forwardPct) <= 50) || !(Math.abs(atm) <= 100) || !(Math.abs(skew) <= 100)
                || !(Math.abs(curvature) <= 100)) {
                throw new IllegalArgumentException("stress parameters out of range");
            }
        }
    }

    /**
     * One held contract. Vols are null for the futures.
     *
     * @param clamped the strike is outside the curve (0.8 to 1.2 of the futures) or its stressed
     *                vol was floored: the vol is the nearest the curve has
     */
    record Row(String instrumentId, Boolean call, Double strike, int position, Double ivNow, Double ivStress,
               double priceNow, double priceStress, double pnlChange, boolean clamped) {
    }

    /**
     * @param error why there is no result, empty otherwise; every number is then zero
     */
    record Result(String requestId, String chainId, long asOf, long curveAt, double forwardNow, double forwardStress,
                  double pnlChange, List<Row> rows, String error) {
        static Result failed(Request request, long nowMs, String error) {
            return new Result(request.requestId(), request.chainId(), nowMs, 0, 0, 0, 0, List.of(), error);
        }
    }
}
