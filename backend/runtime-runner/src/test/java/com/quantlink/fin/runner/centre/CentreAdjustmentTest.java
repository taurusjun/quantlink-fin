package com.quantlink.fin.runner.centre;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.center.BandCalibration;
import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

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

    // ------------------------------------------------------------------ the centre service's adjustments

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

    /** The control plane's receipt endpoint: takes receipts unless down, refuses the ones it is told to. */
    private static final class FakeReceipts implements CentreAdjustments.Receipts {
        boolean down;
        String refuse = "";
        final List<JsonNode> taken = new ArrayList<>();

        @Override
        public int send(String json) {
            if (down) return 0;
            if (!refuse.isEmpty() && json.contains(refuse)) return 400;
            try {
                taken.add(JSON.readTree(json));
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
            return 200;
        }

        List<String> stages() {
            return taken.stream().map(node -> node.path("revision").asLong() + " " + node.path("stage").asText())
                .toList();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode version(long revision) throws IOException {
        return JSON.readTree("{\"chainId\":\"PL612\",\"revision\":" + revision + ",\"offsets\":{\"9600\":0.005},"
            + "\"expiryKind\":\"PERIOD\",\"expiryDay\":null}");
    }

    private static SurfaceCenter.View fitted() {
        double[] center = new double[SurfaceCenter.KGRID.length];
        Arrays.fill(center, 0.2);
        double[] lag = new double[BandCalibration.NBK];
        double[] loo = new double[BandCalibration.NBK];
        Arrays.fill(lag, 0.004);
        Arrays.fill(loo, 0.001);
        return new SurfaceCenter.View(1_796_000_000_000L, LocalDate.of(2026, 12, 21), 0.05, F, center,
            new BandProfile(2.1, lag, loo), LocalDate.of(2026, 12, 14), true, 640, StrikeOffsets.NONE);
    }

    private static CentreFrame frame(long seq, long revision, Map<Double, Double> offsets) {
        SurfaceCenter.View view = revision == 0 ? fitted() : adjustment(revision, offsets).apply(fitted(), STRIKES);
        return new CentreFrame("PL612", "pl", CentreFrame.SCHEME, CentreFrame.Status.READY, seq,
            1_796_000_000_000L + seq * 60_000, view, revision, 33_300, 0.0025, 0.0003, 0.0021, 0.5, "");
    }

    @Test
    void aPushedVersionIsSavedBeforeItIsUsedAndItsReceiptsCarryTheFramesValues(@TempDir Path dir) throws IOException {
        FakeTarget target = new FakeTarget();
        FakeReceipts receipts = new FakeReceipts();
        CentreAdjustments adjustments = new CentreAdjustments(new CentreAdjustmentFiles(dir), receipts, "centre-1");
        adjustments.restore(target);
        assertTrue(adjustments.offer(version(3), target), "a new version republishes at once");
        assertEquals(3, target.adjustRevision("PL612"));
        assertEquals(3, new CentreAdjustmentFiles(dir).load("PL612").revision());
        assertFalse(adjustments.offer(version(3), target), "the same version is not adopted twice");
        adjustments.flush(target);
        assertEquals(List.of("3 RECEIVED", "3 RECEIVED"), receipts.stages(), "a repeat is acknowledged again, stored once");

        adjustments.published(frame(41, 3, Map.of(9600.0, 0.005)));
        adjustments.published(frame(42, 3, Map.of(9600.0, 0.005)));
        adjustments.flush(target);
        JsonNode applied = receipts.taken.get(2);
        assertEquals("3 APPLIED", receipts.stages().get(2));
        assertEquals(3, receipts.taken.size(), "APPLIED once, for the first frame carrying it");
        assertEquals("centre-1", applied.path("source").asText());
        assertEquals(41, applied.path("frameSeq").asLong());
        assertEquals("FIRST", applied.path("valuesKind").asText());
        JsonNode value = applied.path("values").get(0);
        assertEquals(1, applied.path("values").size(), "only the strikes with an offset");
        assertEquals(9600, value.path("strike").asDouble());
        assertEquals(0.2, value.path("centreRaw").asDouble(), 1e-12);
        assertEquals(0.005, value.path("offset").asDouble(), 1e-12);
        assertEquals(0.205, value.path("centreAdjusted").asDouble(), 1e-12);
        assertTrue(value.path("thetaC").asDouble() > 0);

        // a newer version replaces it: the last frame of the old one goes back with REPLACED
        assertTrue(adjustments.offer(version(4), target));
        adjustments.published(frame(43, 4, Map.of(9600.0, 0.005)));
        // then it expires: EXPIRED with the last values of revision 4
        adjustments.published(frame(44, 0, Map.of()));
        adjustments.flush(target);
        assertEquals(List.of("3 RECEIVED", "3 RECEIVED", "3 APPLIED", "4 RECEIVED", "3 REPLACED", "4 APPLIED",
            "4 EXPIRED"), receipts.stages());
        JsonNode replaced = receipts.taken.get(4);
        assertEquals(42, replaced.path("frameSeq").asLong(), "the last frame that carried revision 3");
        assertEquals("LAST", replaced.path("valuesKind").asText());
        assertEquals(43, receipts.taken.get(6).path("frameSeq").asLong());
    }

    @Test
    void receiptsWaitInOrderWhileTheControlPlaneIsDownAndAMalformedOneIsDropped(@TempDir Path dir)
            throws IOException {
        FakeTarget target = new FakeTarget();
        FakeReceipts receipts = new FakeReceipts();
        CentreAdjustments adjustments = new CentreAdjustments(new CentreAdjustmentFiles(dir), receipts, "centre-1");
        adjustments.restore(target);
        receipts.down = true;
        adjustments.offer(version(3), target);
        adjustments.published(frame(41, 3, Map.of(9600.0, 0.005)));
        adjustments.flush(target);
        assertEquals(2, adjustments.pendingReceipts());
        receipts.down = false;
        receipts.refuse = "\"RECEIVED\"";
        adjustments.flush(target);
        assertEquals(0, adjustments.pendingReceipts(), "a refused receipt does not hold back the rest");
        assertEquals(List.of("3 APPLIED"), receipts.stages());
    }

    @Test
    void theLocalCopyIsInForceBeforeTheControlPlaneAnswersAndAnOlderPushNeverReplacesIt(@TempDir Path dir)
            throws IOException {
        CentreAdjustmentFiles files = new CentreAdjustmentFiles(dir);
        files.save(CentreAdjustment.parse(version(5)));
        FakeTarget target = new FakeTarget();
        FakeReceipts receipts = new FakeReceipts();
        CentreAdjustments adjustments = new CentreAdjustments(files, receipts, "centre-1");
        adjustments.restore(target);
        assertEquals(5, target.adjustRevision("PL612"));
        assertFalse(adjustments.offer(version(4), target));
        assertEquals(5, target.adjustRevision("PL612"));
        // expired while no frame of this process carried it: EXPIRED without values
        target.expired.put("PL612", 5L);
        adjustments.flush(target);
        assertEquals(List.of("5 EXPIRED"), receipts.stages());
        assertTrue(receipts.taken.get(0).path("values").isMissingNode());
    }

    @Test
    void anUnreadableVersionIsRejectedAndARolledEngineGetsItsLocalCopies(@TempDir Path dir) throws IOException {
        CentreAdjustmentFiles files = new CentreAdjustmentFiles(dir);
        files.save(CentreAdjustment.parse(version(2)));
        FakeReceipts receipts = new FakeReceipts();
        CentreAdjustments adjustments = new CentreAdjustments(files, receipts, "centre-1");
        FakeTarget first = new FakeTarget();
        adjustments.restore(first);
        FakeTarget rolled = new FakeTarget();
        assertFalse(adjustments.offer(JSON.readTree("{\"chainId\":\"PL612\",\"revision\":6,\"offsets\":{\"x\":1},"
            + "\"expiryKind\":\"SOMETIME\"}"), rolled));
        assertEquals(2, rolled.adjustRevision("PL612"), "the rolled engine has the local copy");
        adjustments.flush(rolled);
        assertEquals(List.of("6 REJECTED"), receipts.stages());
        assertFalse(receipts.taken.get(0).path("detail").asText().isEmpty());
    }

    // ------------------------------------------------------------------ the link to the control plane

    /** A socket that records what is sent and completes every send at once. */
    private static final class FakeSocket implements WebSocket {
        final List<String> sent = new ArrayList<>();

        @Override
        public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            sent.add(data.toString());
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPing(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPong(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public void request(long n) {
        }

        @Override
        public String getSubprotocol() {
            return "";
        }

        @Override
        public boolean isOutputClosed() {
            return false;
        }

        @Override
        public boolean isInputClosed() {
            return false;
        }

        @Override
        public void abort() {
        }
    }

    @Test
    void theLinkSaysHelloHeartsBeatsHandsOverPushesAndRedialsAfterALoss() {
        List<JsonNode> got = new ArrayList<>();
        List<FakeSocket> sockets = new ArrayList<>();
        boolean[] reachable = {false};
        CentreAdjustLink link = new CentreAdjustLink("centre-1", () -> List.of("PL612"), listener -> {
            if (!reachable[0]) return CompletableFuture.failedFuture(new IOException("refused"));
            FakeSocket socket = new FakeSocket();
            sockets.add(socket);
            listener.onOpen(socket);
            return CompletableFuture.completedFuture(socket);
        }, got::add);
        link.tick(0);
        assertFalse(link.connected());
        reachable[0] = true;
        link.tick(500);
        assertTrue(sockets.isEmpty(), "dialled again only after the back-off");
        link.tick(System.currentTimeMillis() + 1_000);
        assertTrue(link.connected());
        FakeSocket socket = sockets.get(0);
        assertTrue(socket.sent.get(0).startsWith("{\"type\":\"hello\",\"serviceId\":\"centre-1\",\"chains\":[\"PL612\"]"));
        link.tick(System.currentTimeMillis() + 5_000);
        assertTrue(socket.sent.get(1).startsWith("{\"type\":\"heartbeat\""));

        // the snapshot after hello, split in two parts, then a push
        link.onText(socket, "{\"type\":\"snapshot\",\"adjustments\":[{\"chainId\":\"PL612\",", false);
        link.onText(socket, "\"revision\":3}]}", true);
        link.onText(socket, "{\"type\":\"centre_adjustment\",\"adjustment\":{\"chainId\":\"PL612\",\"revision\":4}}",
            true);
        assertEquals(List.of(3L, 4L), got.stream().map(node -> node.path("revision").asLong()).toList());

        link.onClose(socket, 1006, "gone");
        assertFalse(link.connected());
        link.tick(System.currentTimeMillis() + 10_000);
        assertTrue(link.connected());
        assertEquals(2, sockets.size());
        assertTrue(sockets.get(1).sent.get(0).contains("\"hello\""), "every reconnect says hello again");
        // a late report about the old socket does not drop the new one
        link.onError(socket, new IOException("late"));
        assertTrue(link.connected());
    }
}
