package com.quantlink.fin.runner.centre;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CentreAdjustmentTest {
    private static final double F = 9600;
    private static final List<Double> STRIKES = List.of(9400.0, 9500.0, 9600.0, 9700.0, 9800.0);

    private static CentreAdjustment adjustment(long revision, Map<Double, Double> offsets) {
        return new CentreAdjustment("PL612", revision, new TreeMap<>(offsets), CentreAdjustment.Kind.DAY_CLOSE,
            LocalDate.of(2026, 12, 21));
    }

    @Test
    void anOffsetTravelsWithItsNeighbouringStrikesAtZeroAndNothingElse() {
        StrikeOffsets knots = adjustment(1, Map.of(9600.0, 0.005)).knots(STRIKES);
        assertArrayEquals(new double[] {9500, 9600, 9700}, knots.strikes());
        assertArrayEquals(new double[] {0, 0.005, 0}, knots.offsets());
        assertEquals(0.005, knots.at(9600), 0);
        assertEquals(0.0, knots.at(9500), 0);
        assertEquals(0.0, knots.at(9400), 0);
        // linear in ln K between strikes
        double w = Math.log(9550.0 / 9500) / Math.log(9600.0 / 9500);
        assertEquals(0.005 * w, knots.at(9550), 1e-15);
    }

    @Test
    void beyondTheOutermostStrikeTheOffsetStaysFlat() {
        StrikeOffsets knots = adjustment(1, Map.of(9800.0, -0.01)).knots(STRIKES);
        assertArrayEquals(new double[] {9700, 9800}, knots.strikes());
        assertEquals(-0.01, knots.at(9900), 0);
        assertEquals(0.0, knots.at(9400), 0);
        // a strike the chain does not list still counts
        StrikeOffsets off = adjustment(1, Map.of(9650.0, 0.002)).knots(STRIKES);
        assertArrayEquals(new double[] {9600, 9650, 9700}, off.strikes());
    }

    @Test
    void theViewKeepsItsCentreAndBandAndReadsTheOffsetAtTheStrike() {
        double[] center = new double[SurfaceCenter.KGRID.length];
        Arrays.fill(center, 0.2);
        SurfaceCenter.View view = new SurfaceCenter.View(1, LocalDate.of(2026, 12, 21), 0.05, F, center, null,
            LocalDate.of(2026, 12, 14), true, 10, StrikeOffsets.NONE);
        SurfaceCenter.View moved = adjustment(1, Map.of(9600.0, 0.005)).apply(view, STRIKES);
        assertEquals(0.205, moved.centerAt(Math.log(9600 / F), 9600), 1e-15);
        assertEquals(0.2, moved.centerAt(Math.log(9400 / F), 9400), 1e-15);
        assertArrayEquals(center, moved.center(), 0, "the fitted centre is not touched");
        assertEquals(view.forward(), moved.forward());
        assertTrue(adjustment(2, Map.of()).knots(STRIKES).isEmpty());
    }

    @Test
    void aDayCloseVersionEndsWithItsTradingDayAndAPeriodOneDoesNot() {
        CentreAdjustment day = adjustment(1, Map.of());
        assertTrue(day.inForce(LocalDate.of(2026, 12, 21)));
        // the night session after the close belongs to the next trading day
        assertFalse(day.inForce(LocalDate.of(2026, 12, 22)));
        CentreAdjustment period = new CentreAdjustment("PL612", 2, new TreeMap<>(), CentreAdjustment.Kind.PERIOD, null);
        assertTrue(period.inForce(LocalDate.of(2027, 1, 30)));
        assertThrows(IllegalArgumentException.class, () -> new CentreAdjustment("PL612", 2, new TreeMap<>(),
            CentreAdjustment.Kind.PERIOD, LocalDate.of(2026, 12, 21)));
        assertThrows(IllegalArgumentException.class, () -> new CentreAdjustment("PL612", 0, new TreeMap<>(),
            CentreAdjustment.Kind.PERIOD, null));
    }

    @Test
    void theControlPlanesViewAndTheLocalFileReadTheSame(@TempDir Path dir) throws IOException {
        JsonNode row = new ObjectMapper().readTree("{\"chainId\":\"PL612\",\"revision\":7,"
            + "\"offsets\":{\"9600\":0.005,\"9650.5\":-0.002},\"expiryKind\":\"DAY_CLOSE\",\"expiryDay\":\"2026-12-21\","
            + "\"reason\":\"r\",\"operator\":\"t1\"}");
        CentreAdjustment parsed = CentreAdjustment.parse(row);
        assertEquals(7, parsed.revision());
        assertEquals(-0.002, parsed.offsets().get(9650.5));
        CentreAdjustmentFiles files = new CentreAdjustmentFiles(dir);
        assertNull(files.load("PL612"));
        files.save(parsed);
        CentreAdjustment back = files.load("PL612");
        assertEquals(parsed, back);
    }

    // ------------------------------------------------------------------ the centre service's sync loop

    /** A centre that holds one version per chain and reports expiries once. */
    private static final class FakeTarget implements CentreAdjustments.Target {
        final Map<String, CentreAdjustment> held = new LinkedHashMap<>();
        final Map<String, Long> expired = new LinkedHashMap<>();

        @Override
        public List<String> chainIds() {
            return List.of("PL612");
        }

        @Override
        public long adjustRevision(String chainId) {
            return held.containsKey(chainId) ? held.get(chainId).revision() : 0;
        }

        @Override
        public boolean setAdjustment(CentreAdjustment adjustment) {
            if (adjustRevision(adjustment.chainId()) >= adjustment.revision()) return false;
            held.put(adjustment.chainId(), adjustment);
            return true;
        }

        @Override
        public Map<String, Long> newlyExpiredAdjustments() {
            Map<String, Long> out = new LinkedHashMap<>(expired);
            expired.clear();
            return out;
        }
    }

    private static final class FakeSource implements CentreAdjustments.Source {
        String rows = "[]";
        boolean down;
        final List<String> acks = new ArrayList<>();

        @Override
        public String fetch(List<String> chainIds) throws IOException {
            if (down) throw new IOException("connection refused");
            return rows;
        }

        @Override
        public boolean ack(String chainId, long revision, String state) {
            if (down) return false;
            acks.add(chainId + "#" + revision + " " + state);
            return true;
        }
    }

    private static String row(long revision) {
        return "[{\"chainId\":\"PL612\",\"revision\":" + revision + ",\"offsets\":{\"9600\":0.005},"
            + "\"expiryKind\":\"PERIOD\",\"expiryDay\":null}]";
    }

    @Test
    void aNewerVersionIsSavedAdoptedAndAcknowledgedOnceItsFramesCarryIt(@TempDir Path dir) throws IOException {
        FakeTarget target = new FakeTarget();
        FakeSource source = new FakeSource();
        CentreAdjustments sync = new CentreAdjustments(new CentreAdjustmentFiles(dir), source);
        sync.restore(target);
        source.rows = row(3);
        assertTrue(sync.sync(target), "a new version republishes at once");
        assertEquals(3, target.adjustRevision("PL612"));
        assertEquals(3, new CentreAdjustmentFiles(dir).load("PL612").revision());
        assertTrue(source.acks.isEmpty(), "applied only once a frame carries it");
        sync.published("PL612", 3);
        assertFalse(sync.sync(target), "the same version is not adopted twice");
        assertEquals(List.of("PL612#3 APPLIED"), source.acks);
        sync.sync(target);
        assertEquals(1, source.acks.size(), "each receipt once");

        target.expired.put("PL612", 3L);
        source.down = true;
        sync.sync(target);
        source.down = false;
        sync.sync(target);
        assertEquals("PL612#3 EXPIRED", source.acks.get(source.acks.size() - 1), "an undelivered receipt is retried");
    }

    @Test
    void theLocalCopyStaysInForceWhileTheControlPlaneIsDown(@TempDir Path dir) throws IOException {
        CentreAdjustmentFiles files = new CentreAdjustmentFiles(dir);
        files.save(CentreAdjustment.parse(new ObjectMapper().readTree(row(5)).get(0)));
        FakeTarget target = new FakeTarget();
        FakeSource source = new FakeSource();
        source.down = true;
        CentreAdjustments sync = new CentreAdjustments(files, source);
        sync.restore(target);
        assertEquals(5, target.adjustRevision("PL612"));
        assertFalse(sync.sync(target));
        assertEquals(5, target.adjustRevision("PL612"));
        // an older copy in the database never replaces the newer local one
        source.down = false;
        source.rows = row(4);
        assertFalse(sync.sync(target));
        assertEquals(5, target.adjustRevision("PL612"));
    }

    @Test
    void aRolledEngineGetsItsChainsLocalCopies(@TempDir Path dir) throws IOException {
        CentreAdjustmentFiles files = new CentreAdjustmentFiles(dir);
        files.save(CentreAdjustment.parse(new ObjectMapper().readTree(row(2)).get(0)));
        CentreAdjustments sync = new CentreAdjustments(files, new FakeSource());
        FakeTarget first = new FakeTarget();
        sync.restore(first);
        FakeTarget rolled = new FakeTarget();
        sync.sync(rolled);
        assertEquals(2, rolled.adjustRevision("PL612"));
    }
}
