package com.quantlink.fin.runtime.panel.center;

import com.quantlink.fin.runtime.panel.fit.InstantCurve;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The session clock and the band's evaluation, against values printed by the
 * research's own {@code quoting/sessions.py} and {@code quoting/d_center.py}.
 */
class CenterBandTest {
    @Test
    void theSessionClockCountsOnlyTradingSeconds() {
        ProductSessions al = ProductSessions.of("al");
        assertEquals(27900.0, al.daySeconds());
        assertEquals(27900.0, al.halfLifeSeconds());
        assertEquals(1800.0, al.sessionSeconds(LocalDateTime.of(2026, 8, 25, 21, 30)));
        assertEquals(12600.0, al.sessionSeconds(LocalDateTime.of(2026, 8, 26, 0, 30)));
        assertEquals(23400.0, al.sessionSeconds(LocalDateTime.of(2026, 8, 26, 13, 45)));
        assertEquals(18000.0, ProductSessions.of("ag").sessionSeconds(LocalDateTime.of(2026, 8, 26, 2, 0)));
        assertEquals(33300.0, ProductSessions.of("ag").daySeconds());
        assertEquals(11700.0, ProductSessions.of("pl").sessionSeconds(LocalDateTime.of(2026, 8, 26, 10, 20)));
        assertEquals(20700.0, ProductSessions.of("pl").daySeconds());
        ProductSessions pt = ProductSessions.of("pt");
        assertEquals(13470.0, pt.sessionSeconds(LocalDateTime.of(2026, 8, 26, 14, 59, 30)));
        assertEquals(13500.0, pt.daySeconds());
        assertTrue(al.inSession(LocalDateTime.of(2026, 8, 26, 0, 59)));
        assertFalse(al.inSession(LocalDateTime.of(2026, 8, 26, 1, 0)));
        assertFalse(al.inSession(LocalDateTime.of(2026, 8, 26, 10, 20)));
    }

    @Test
    void aProductTheResearchNeverRegisteredHasNoCentre() {
        assertThrows(IllegalArgumentException.class, () -> ProductSessions.of("zz"));
        assertThrows(IllegalArgumentException.class, () -> IvPrior.bundled().sigmaIv("zz"));
        assertEquals(0.008006039999999987, IvPrior.bundled().sigmaIv("al"), 1e-15);
    }

    @Test
    void theBandMatchesTheResearchEvaluator() {
        double[] center = new double[SurfaceCenter.KGRID.length];
        for (int i = 0; i < center.length; i++) {
            double k = SurfaceCenter.KGRID[i];
            center[i] = 0.11 + 0.3 * k * k;
        }
        double[] lag = new double[12];
        double[] loo = new double[12];
        for (int b = 0; b < 12; b++) {
            lag[b] = 0.002 + (0.004 - 0.002) * b / 11.0;
            loo[b] = 0.0003 + (0.0006 - 0.0003) * b / 11.0;
        }
        BandProfile profile = new BandProfile(2.3, lag, loo);
        double forward = 24000.0;
        double[][] expected = {
            // strike, theta_c, centre
            {23000.0, 0.008122879074737596, 0.11054376687762385},
            {24000.0, 0.009205929618035943, 0.11000009902599697},
            {24500.0, 0.009205929618035943, 0.11012784407784598},
            // deep wings: one tick of premium is a huge vol, the band shuts them out
            {20000.0, 2740916.1292428947, 0.11997253168983417},
            {28000.0, 7197.173393133051, 0.11712892788068736},
        };
        for (double[] row : expected) {
            double k = Math.log(row[0] / forward);
            // the research ran these with its fixed OPT_TICK = 0.5
            assertEquals(row[1], CenterBand.thetaC(CenterBand.centerAt(center, k), profile, forward, 0.05, 0.5, k),
                Math.abs(row[1]) * 1e-9, "theta_c at " + row[0]);
            assertEquals(row[2], CenterBand.centerAt(center, k), 1e-12, "centre at " + row[0]);
        }
        BandProfile zero = new BandProfile(1.645, new double[12], new double[12]);
        assertEquals(CenterBand.FLOOR_IV,
            CenterBand.thetaC(CenterBand.centerAt(center, Math.log(1.1)), zero, forward, 0.004, 0.5, Math.log(1.1)), 1e-15,
            "a vanishing vega falls back to the constant floor");

        // the tick floor is one tick of the chain's own options: 0.02 is 1/25 of 0.5
        double wing = Math.log(20000.0 / forward);
        assertEquals(2740916.1292428947 * 0.04, CenterBand.thetaC(CenterBand.centerAt(center, wing), profile, forward, 0.05, 0.02, wing),
            2740916.1292428947 * 0.04 * 1e-9, "a finer tick gives a proportionally narrower floor");
        assertEquals(0.009205929618035943, CenterBand.thetaC(CenterBand.centerAt(center, 0.0), profile, forward, 0.05, 0.02, 0.0),
            1e-12, "where the calibrated band is wider than a tick the tick does not matter");
    }

    @Test
    void anEmptyWindowGivesTheFloors() {
        BandProfile profile = BandCalibration.calibrate(List.of(), 0.0005, 0.004);
        assertEquals(1.645, profile.z());
        assertEquals(0.004, profile.sLag()[0]);
        assertEquals(0.0005, profile.sLoo()[11]);
    }

    @Test
    void aRestoredCentreContinuesWhereItStopped() {
        ProductSessions al = ProductSessions.of("al");
        SurfaceCenter first = new SurfaceCenter(al, 0.008);
        LocalDate day = LocalDate.of(2026, 8, 25);
        assertNull(first.state(), "nothing to persist before a seed");
        double[] curve = new double[SurfaceCenter.KGRID.length];
        Arrays.fill(curve, 0.12);
        first.step(frame(LocalDateTime.of(2026, 8, 25, 9, 30), day, 0, curve));
        Arrays.fill(curve, 0.14);
        SurfaceCenter.State state = first.state();

        SurfaceCenter restored = new SurfaceCenter(al, 0.008);
        assertTrue(restored.restore(state, d -> d.equals(day) ? 0 : d.equals(day.plusDays(1)) ? 1 : -1));
        SurfaceCenter.View a = first.step(frame(LocalDateTime.of(2026, 8, 26, 9, 30), day.plusDays(1), 1, curve));
        SurfaceCenter.View b = restored.step(frame(LocalDateTime.of(2026, 8, 26, 9, 30), day.plusDays(1), 1, curve));
        assertArrayEquals(a.center(), b.center(), 1e-15);
        // one full trading day later the EMA moved half way
        assertEquals(0.13, b.center()[80], 1e-12);
        assertFalse(restored.restore(state, d -> -1), "an update the calendar cannot place is not restored");
    }

    private static SurfaceCenter.Frame frame(LocalDateTime local, LocalDate day, int ordinal, double[] curve) {
        double[] none = new double[0];
        return new SurfaceCenter.Frame(local, 0, day, ordinal, 0.05, 24000.0,
            new InstantCurve.Result(true, true, 1.0, 0, 0, false,
                0, 0, 0, Double.NaN, Double.NaN, false, Double.NaN, null, SurfaceCenter.KGRID,
                curve.clone(), curve.clone(), null, none, none, none, none, none, none));
    }
}
