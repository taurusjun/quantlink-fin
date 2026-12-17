package com.quantlink.fin.runtime.panel.fit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the port against the research implementation, frame for frame.
 *
 * <p>The fixture is produced by {@code tools/market-data/gen_instant_c_golden.py},
 * which replays the research's L1 parquet and records, for each frame, the
 * quotes it saw, the points they produced, the warm start and thin-gate
 * reference the fit received and every output of the m17 reference
 * {@code scripts/d_build.py::b2_residual}, leave-one-out errors included.</p>
 *
 * <p>The frame is checked in four stages so a failure says where the port
 * diverged: the points (IV solve and call/put merge), the gate counters (which
 * decide whether the residual is applied at all), and finally the two curves.
 * The curve tolerance is in vol; the reference uses SciPy's trust-region solver,
 * which this port does not reproduce digit for digit, so the curve is what has
 * to agree rather than the five parameters.</p>
 */
class InstantCurveGoldenTest {
    /** Vol tolerance between the Java curve and the reference curve. */
    private static final double CURVE_TOLERANCE = 0.005;
    /**
     * Near the money: the residual's own domain {@code |k| <= DOM}, where the
     * quotes are dense and the comparison meaningful. (It used to be 0.30, which
     * is wider than the whole 161-point grid and so also held the extrapolated
     * wing to 0.002 vol.)
     */
    private static final double CURVE_BAND = 0.10;
    /** Relative vol tolerance of the extrapolated wing, outside the quotes. */
    private static final double WING_RELATIVE = 0.02;
    /**
     * Vol tolerance of a leave-one-out error. It is a residual against the
     * skeleton, so it inherits the skeleton's solver difference.
     */
    private static final double LOO_TOLERANCE = 0.002;

    @Test
    void everyFrameReproducesTheReferenceCurve() throws Exception {
        JsonNode fixture = load();
        JsonNode frames = fixture.get("frames");
        assertTrue(frames.size() >= 6, "fixture should cover several frames");
        int normal = 0;
        int gatedOut = 0;
        int thin = 0;
        for (JsonNode frame : frames) {
            normal += checkFrame(frame) == 1 ? 1 : 0;
            gatedOut += frame.get("expect").get("resOff").asBoolean() ? 1 : 0;
            thin += frame.get("expect").get("thin").asBoolean() ? 1 : 0;
        }
        // the fixture must exercise both branches, otherwise the gate is untested
        assertTrue(normal > 0, "no normal frame in the fixture");
        assertTrue(gatedOut > 0, "no gated-out frame in the fixture");
        assertTrue(thin > 0, "no thin-product frame in the fixture");
    }

    /** @return 1 when the frame was normal, 0 otherwise */
    private int checkFrame(JsonNode frame) throws Exception {
        String label = frame.get("product").asText() + "/" + frame.get("day").asText() + "/"
            + frame.get("kind").asText();
        double tau = frame.get("tau").asDouble();
        double forward = frame.get("forward").asDouble();
        JsonNode expect = frame.get("expect");

        List<SmilePoints.RawQuote> quotes = new ArrayList<>();
        for (JsonNode row : frame.get("rows")) {
            quotes.add(new SmilePoints.RawQuote(
                row.get(0).asText().equals("C"),
                row.get(1).asDouble(),
                row.get(2).asDouble(),
                row.get(3).asDouble(),
                row.get(4).asDouble()));
        }

        // stage 1: the IV solve and the call/put merge
        List<SmilePoint> points = SmilePoints.build(quotes, tau, forward, FitConfig.DEFAULT);
        JsonNode expectedPoints = frame.get("points");
        assertEquals(expectedPoints.size(), points.size(), label + ": point count");
        for (int i = 0; i < points.size(); i++) {
            JsonNode expected = expectedPoints.get(i);
            SmilePoint actual = points.get(i);
            assertEquals(expected.get("K").asDouble(), actual.strike(), 1e-9,
                label + ": strike " + i);
            assertEquals(expected.get("x").asDouble(), actual.x(), 1e-9, label + ": x " + i);
            assertEquals(doubleOrNaN(expected.get("spreadIv")), actual.spreadIv(), 1e-5,
                label + ": spread " + i);
            assertEquals(expected.get("kind").asText().toUpperCase(), actual.kind().name(),
                label + ": kind " + i);
            assertEquals(expected.get("isCall").asBoolean(), actual.call(), label + ": side " + i);
            if (expected.hasNonNull("iv")) {
                // the two solvers differ only in their bracket endpoints
                assertEquals(expected.get("iv").asDouble(), actual.iv(), 1e-5,
                    label + ": vol " + i);
            } else {
                assertTrue(Double.isNaN(actual.iv()), label + ": one-sided point " + i);
            }
        }

        // stage 2: the fit and the gate
        SviFit.Svi previous = frame.get("prevIn").isNull() ? null : svi(frame.get("prevIn"));
        double spreadRef = frame.get("spRef").isNull() ? Double.NaN : frame.get("spRef").asDouble();
        InstantCurve.Result result = InstantCurve.of(points, tau, previous, spreadRef);

        assertEquals(expect.get("ok").asBoolean(), result.fitted(), label + ": fitted");
        assertEquals(expect.get("resOff").asBoolean(), result.gatedOut(), label + ": gated out");
        assertEquals(expect.get("frameNormal").asBoolean(), result.normal(), label + ": normal");
        assertEquals(expect.get("thin").asBoolean(), result.thin(), label + ": thin gate");
        assertEquals(expect.get("nLiq").asInt(), result.liquidPoints(), label + ": liquid");
        assertEquals(expect.get("nLiqL").asInt(), result.liquidLeft(), label + ": liquid left");
        assertEquals(expect.get("nLiqR").asInt(), result.liquidRight(), label + ": liquid right");
        assertEquals(expect.get("nAtm").asInt(), result.pointsAtm(), label + ": atm");
        assertEquals(expect.get("nUsed").asInt(), result.pointsInDomain(), label + ": in domain");
        assertEquals(doubleOrNaN(expect.get("medSp")), result.medianSpread(), 1e-6,
            label + ": median spread");
        assertEquals(doubleOrNaN(expect.get("medCap")), result.medianSpreadCap(), 1e-6,
            label + ": spread cap");
        assertEquals(expect.get("alpha").asDouble(), result.alpha(), 1e-4, label + ": alpha");

        // stage 3: the curves
        JsonNode expectedRaw = expect.get("sRaw");
        if (expectedRaw == null || expectedRaw.isNull()) {
            assertNull(result.raw(), label + ": no skeleton expected");
            return 0;
        }
        assertNotNull(result.raw(), label + ": skeleton expected");
        double[] expectedRawArray = doubles(expectedRaw);
        double[] quoted = doubles(expect.get("ks"));
        assertCurve(expectedRawArray, result.raw(), result.ks(), quoted, label + ": skeleton");
        double[] expectedInstant = doubles(expect.get("sInst"));
        assertCurve(expectedInstant, result.instant(), result.ks(), quoted, label + ": instant curve");

        if (!result.gatedOut()) {
            for (int i = 0; i < result.ks().length; i++) {
                if (Math.abs(result.ks()[i]) > CURVE_BAND) continue;
                assertEquals(expectedInstant[i], result.instant()[i], 0.002,
                    label + ": instant near the money at k=" + result.ks()[i]);
            }
            assertTrue(result.alpha() > 0, label + ": applied residual must have a shrink factor");
        }
        // stage 4: the in-domain points and their leave-one-out errors, which calibrate the band
        double[] expectedLoo = doubles(expect.get("looDom"));
        assertEquals(expectedLoo.length, result.domainLoo().length, label + ": loo count");
        assertArrayEquals(doubles(expect.get("ksDom")), result.domainKs(), 1e-6, label + ": loo ks");
        assertArrayEquals(doubles(expect.get("ivDom")), result.domainIvs(), 1e-5, label + ": loo ivs");
        assertArrayEquals(expectedLoo, result.domainLoo(), LOO_TOLERANCE, label + ": loo errors");

        assertFalse(result.gatedOut() && result.coefficients() != null,
            label + ": a gated frame must not carry coefficients");
        return result.normal() ? 1 : 0;
    }

    /**
     * Inside the span of the quotes the curves agree to {@link #CURVE_TOLERANCE};
     * beyond it the wing is pure extrapolation of five parameters the two
     * solvers settle differently, so there it only has to agree to
     * {@link #WING_RELATIVE} of the vol (a 50 % vol product like pl moves the
     * far wing by half a point between solvers).
     */
    private static void assertCurve(double[] expected, double[] actual, double[] grid,
                                    double[] quoted, String label) {
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        for (double k : quoted) {
            lo = Math.min(lo, k);
            hi = Math.max(hi, k);
        }
        assertEquals(expected.length, actual.length, label + ": length");
        for (int i = 0; i < expected.length; i++) {
            boolean inside = grid[i] >= lo && grid[i] <= hi;
            double tolerance = inside ? CURVE_TOLERANCE
                : Math.max(CURVE_TOLERANCE, WING_RELATIVE * Math.abs(expected[i]));
            assertEquals(expected[i], actual[i], tolerance, label + " at k=" + grid[i]);
        }
    }

    private static SviFit.Svi svi(JsonNode node) {
        return new SviFit.Svi(node.get(0).asDouble(), node.get(1).asDouble(),
            node.get(2).asDouble(), node.get(3).asDouble(), node.get(4).asDouble());
    }

    /** A JSON null means "not finite" on the reference side. */
    private static double doubleOrNaN(JsonNode node) {
        return node == null || node.isNull() ? Double.NaN : node.asDouble();
    }

    private static double[] doubles(JsonNode node) {
        double[] out = new double[node.size()];
        for (int i = 0; i < node.size(); i++) out[i] = node.get(i).asDouble();
        return out;
    }

    private static JsonNode load() throws Exception {
        try (InputStream in = InstantCurveGoldenTest.class
            .getResourceAsStream("/panel/instant_c_golden.json")) {
            assertNotNull(in, "the golden fixture is missing");
            return new ObjectMapper().readTree(in);
        }
    }
}
