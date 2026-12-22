package com.quantlink.fin.runner.centre;

import com.quantlink.fin.aeron.AeronMediaDriverMain;
import com.quantlink.fin.runtime.panel.center.BandCalibration;
import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The centre stream over a real media driver, as the centre service and its readers use it. */
class CentreStreamTest {
    private static CentreFrame frame(long seq) {
        return new CentreFrame("PL612", "pl", CentreFrame.SCHEME, CentreFrame.Status.SEEDING, seq, 1_000 + seq,
            null, 0, 33_300, 0.002, 0.0003, 0.002, 0.5, "");
    }

    /** Polls until {@code count} frames arrived or {@code timeoutMs} passed. */
    private static void await(CentreSubscriber reader, List<CentreFrame> got, int count, long timeoutMs)
            throws InterruptedException {
        long until = System.currentTimeMillis() + timeoutMs;
        while (got.size() < count && System.currentTimeMillis() < until) {
            if (reader.poll() == 0) Thread.sleep(10);
        }
    }

    @Test
    void aCentreFrameAndAnInstantCurveOnTheSameStreamReachTheirOwnListeners(@TempDir Path dir) throws Exception {
        String aeronDir = dir.resolve("aeron").toString();
        List<CentreFrame> got = new CopyOnWriteArrayList<>();
        List<InstantCurveFrame> curves = new CopyOnWriteArrayList<>();
        double[] iv = new double[SurfaceCenter.KGRID.length];
        for (int i = 0; i < iv.length; i++) iv[i] = 0.2 + i * 1e-4;
        try (AutoCloseable driver = AeronMediaDriverMain.embedded(aeronDir);
             CentrePublisher publisher = new CentrePublisher(aeronDir);
             CentreSubscriber reader = new CentreSubscriber(aeronDir, got::add, curves::add)) {
            InstantCurveFrame curve = new InstantCurveFrame("PL612", 9, 5_000, 4_000, 8650.5, 0.05, 0.02, iv);
            InstantCurveFrame none = new InstantCurveFrame("PL612", 10, 6_000, 5_500, Double.NaN, 0.05, 0.02,
                new double[0]);
            long until = System.currentTimeMillis() + 10_000;
            while (!publisher.publish(curve) && System.currentTimeMillis() < until) {
                reader.poll();
                Thread.sleep(10);
            }
            assertTrue(publisher.publish(frame(1)));
            assertTrue(publisher.publish(none));
            while ((curves.size() < 2 || got.isEmpty()) && System.currentTimeMillis() < until) {
                if (reader.poll() == 0) Thread.sleep(10);
            }
        }
        assertEquals(1, got.size());
        assertEquals(2, curves.size());
        InstantCurveFrame back = curves.get(0);
        assertEquals("PL612", back.chainId());
        assertEquals(9, back.seq());
        assertEquals(4_000, back.fittedAt());
        assertEquals(8650.5, back.forward());
        assertEquals(0.05, back.tau());
        assertEquals(0.02, back.rate());
        assertArrayEquals(iv, back.iv());
        assertFalse(curves.get(1).hasCurve());
    }

    @Test
    void framesReachAReaderThroughTheDriver(@TempDir Path dir) throws Exception {
        String aeronDir = dir.resolve("aeron").toString();
        List<CentreFrame> got = new CopyOnWriteArrayList<>();
        try (AutoCloseable driver = AeronMediaDriverMain.embedded(aeronDir);
             CentrePublisher publisher = new CentrePublisher(aeronDir);
             CentreSubscriber reader = new CentreSubscriber(aeronDir, got::add, curve -> { })) {
            reader.poll();
            // the publication connects once the reader's image is up
            long until = System.currentTimeMillis() + 5_000;
            while (!publisher.publish(frame(1)) && System.currentTimeMillis() < until) Thread.sleep(10);
            assertTrue(publisher.publish(frame(2)));
            await(reader, got, 2, 5_000);
            assertEquals(2, got.size(), got.toString());
            assertEquals(2, got.get(got.size() - 1).seq());
            assertEquals("PL612", got.get(0).chainId());
        }
    }

    /** A frame as the centre service sends it once fitted: the full grid and band arrays, several MTUs long. */
    private static CentreFrame fittedFrame(long seq) {
        double[] center = new double[SurfaceCenter.KGRID.length];
        for (int i = 0; i < center.length; i++) center[i] = 0.2 + i * 1e-4;
        double[] lag = new double[BandCalibration.NBK];
        double[] loo = new double[BandCalibration.NBK];
        Arrays.fill(lag, 0.004);
        Arrays.fill(loo, 0.001);
        SurfaceCenter.View view = new SurfaceCenter.View(1_796_000_000_000L, LocalDate.of(2026, 12, 22), 0.09,
            11_868.5, center, new BandProfile(2.1, lag, loo), LocalDate.of(2026, 12, 22), false, 12,
            StrikeOffsets.NONE);
        return new CentreFrame("ag2702", "ag", CentreFrame.SCHEME, CentreFrame.Status.WARMING, seq, 1_000 + seq,
            view, 0, 33_300, 0.002, 0.0003, 0.002, 0.5, "");
    }

    @Test
    void aFittedFrameLargerThanOneMtuArrivesWhole(@TempDir Path dir) throws Exception {
        String aeronDir = dir.resolve("aeron").toString();
        List<CentreFrame> got = new CopyOnWriteArrayList<>();
        CentreFrame sent = fittedFrame(7);
        try (AutoCloseable driver = AeronMediaDriverMain.embedded(aeronDir);
             CentrePublisher publisher = new CentrePublisher(aeronDir);
             CentreSubscriber reader = new CentreSubscriber(aeronDir, got::add, curve -> { })) {
            reader.poll();
            long until = System.currentTimeMillis() + 5_000;
            while (!publisher.publish(sent) && System.currentTimeMillis() < until) Thread.sleep(10);
            await(reader, got, 1, 5_000);
            assertEquals(1, got.size(), "a fragmented frame never reached the reader");
            CentreFrame frame = got.get(0);
            assertEquals(CentreFrame.Status.WARMING, frame.status());
            assertArrayEquals(sent.view().center(), frame.view().center(), 0);
            assertArrayEquals(sent.view().profile().sLag(), frame.view().profile().sLag(), 0);
            assertEquals(LocalDate.of(2026, 12, 22), frame.view().tradingDay());
        }
    }

    @Test
    void neitherEndFailsWithoutADriverAndTheReaderConnectsWhenOneStarts(@TempDir Path dir) throws Exception {
        String aeronDir = dir.resolve("aeron").toString();
        List<CentreFrame> got = new CopyOnWriteArrayList<>();
        try (CentrePublisher publisher = new CentrePublisher(aeronDir);
             CentreSubscriber reader = new CentreSubscriber(aeronDir, got::add, curve -> { })) {
            // no driver: nothing sent, nothing read, nobody throws
            assertFalse(publisher.publish(frame(1)));
            assertEquals(0, reader.poll());
            try (AutoCloseable driver = AeronMediaDriverMain.embedded(aeronDir)) {
                // both ends retry every five seconds
                long until = System.currentTimeMillis() + 15_000;
                while (got.isEmpty() && System.currentTimeMillis() < until) {
                    publisher.publish(frame(2));
                    reader.poll();
                    Thread.sleep(20);
                }
                assertFalse(got.isEmpty(), "the reader never got a frame after the driver started");
            }
        }
    }
}
