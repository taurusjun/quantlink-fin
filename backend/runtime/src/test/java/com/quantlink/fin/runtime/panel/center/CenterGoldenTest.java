package com.quantlink.fin.runtime.panel.center;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.fit.InstantCurve;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the centre and its band calibration against the research's own
 * {@code stage_b34} (m17), frame for frame.
 *
 * <p>The fixture ({@code tools/market-data/gen_center_golden.py}) feeds the
 * research's persisted B2 products — every grid frame's instant curve, gate
 * flags and calibration points — through {@code stage_b34} and records what it
 * persists for the engine days. This test feeds the same frames through
 * {@link SurfaceCenter} from the first warm-up day on and compares the EMA
 * centre, z and the per-bucket sigmas of every persisted frame. The inputs are
 * bit-identical on both sides, so the comparison is tight: the centre to the
 * float32 precision the research stores it in, the band to rounding.</p>
 *
 * <p>pl covers a thin product with a data-driven floor above the constant one,
 * al a liquid product; both include warm-up days, a day change in the middle of
 * the window and five-minute block boundaries.</p>
 */
class CenterGoldenTest {
    private static final double CENTER_TOLERANCE = 2e-6;
    private static final double BAND_TOLERANCE = 1e-9;

    @Test
    void everyPersistedFrameMatchesTheResearch() throws Exception {
        JsonNode fixture = load();
        int segments = 0;
        for (JsonNode segment : fixture.get("segments")) {
            checkSegment(segment);
            segments++;
        }
        assertTrue(segments >= 2, "fixture should cover a thin and a liquid product");
    }

    private static void checkSegment(JsonNode segment) {
        String product = segment.get("product").asText();
        SurfaceCenter center = new SurfaceCenter(ProductSessions.of(product),
            segment.get("sigmaIv").asDouble());
        Map<Long, JsonNode> expected = new HashMap<>();
        for (JsonNode item : segment.get("expect")) expected.put(item.get("ts").asLong(), item);

        int compared = 0;
        int centres = 0;
        int zAboveFloor = 0;
        for (JsonNode frame : segment.get("frames")) {
            long ts = frame.get("ts").asLong();
            LocalDateTime local = LocalDateTime.ofInstant(
                Instant.ofEpochSecond(0, ts), ZoneOffset.UTC);
            double tau = frame.get("tau").asDouble();
            InstantCurve.Result fit = frame.get("hasData").asBoolean() ? result(frame, tau) : null;
            SurfaceCenter.View view = center.step(new SurfaceCenter.Frame(local, ts / 1_000_000,
                LocalDate.parse(frame.get("day").asText(), DateTimeFormatter.BASIC_ISO_DATE),
                frame.get("di").asInt(), tau,
                frame.get("F").isNull() ? Double.NaN : frame.get("F").asDouble(), fit));
            JsonNode want = expected.get(ts);
            if (want == null) continue;
            String label = product + " " + local;
            assertNotNull(view, label + ": the research persisted this frame");
            assertEquals(want.get("z").asDouble(), view.profile().z(), BAND_TOLERANCE, label + ": z");
            for (int b = 0; b < BandCalibration.NBK; b++) {
                assertEquals(want.get("sLag").get(b).asDouble(), view.profile().sLag()[b],
                    BAND_TOLERANCE, label + ": s_lag bucket " + b);
                assertEquals(want.get("sLoo").get(b).asDouble(), view.profile().sLoo()[b],
                    BAND_TOLERANCE, label + ": s_loo bucket " + b);
            }
            if (view.profile().z() > BandCalibration.Z_MIN) zAboveFloor++;
            if (want.has("cen")) {
                for (int i = 0; i < SurfaceCenter.KGRID.length; i++) {
                    assertEquals(want.get("cen").get(i).asDouble(), view.center()[i],
                        CENTER_TOLERANCE, label + ": centre at " + i);
                }
                centres++;
            }
            compared++;
        }
        assertEquals(expected.size(), compared, product + ": every persisted frame compared");
        assertTrue(centres > 10, product + ": centre grids compared");
        assertTrue(zAboveFloor > 0, product + ": z calibrated from data at least once");
    }

    /** The parts of an instant-curve result the centre reads, rebuilt from the B2 frame. */
    private static InstantCurve.Result result(JsonNode frame, double tau) {
        boolean valid = frame.get("valid").asBoolean();
        boolean normal = frame.get("normal").asBoolean();
        double[] none = new double[0];
        double[] curve = valid ? doubles(frame.get("s")) : null;
        JsonNode points = frame.get("pts");
        double[] ks = new double[points.size()];
        double[] loo = new double[points.size()];
        double[] ivs = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            ks[i] = points.get(i).get(0).asDouble();
            loo[i] = points.get(i).get(1).asDouble();
            ivs[i] = points.get(i).get(2).asDouble();
        }
        return new InstantCurve.Result(valid, points.isEmpty(), 1.0, 0, 0, normal, 0, 0, 0,
            Double.NaN, Double.NaN, false, Double.NaN, null, SurfaceCenter.KGRID, curve, curve,
            null, none, none, none, ks, ivs, loo);
    }

    private static double[] doubles(JsonNode node) {
        double[] out = new double[node.size()];
        for (int i = 0; i < out.length; i++) out[i] = node.get(i).asDouble();
        return out;
    }

    private static JsonNode load() throws Exception {
        try (InputStream raw = CenterGoldenTest.class.getResourceAsStream("/panel/center_golden.json.gz")) {
            assertNotNull(raw, "the centre golden fixture is missing");
            try (InputStream in = new GZIPInputStream(raw)) {
                return new ObjectMapper().readTree(in);
            }
        }
    }
}
