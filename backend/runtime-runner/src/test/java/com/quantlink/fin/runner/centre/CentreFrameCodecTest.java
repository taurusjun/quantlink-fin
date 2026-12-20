package com.quantlink.fin.runner.centre;

import com.quantlink.fin.runtime.panel.center.BandCalibration;
import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.StrategyPnlEncoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CentreFrameCodecTest {
    private final UnsafeBuffer buffer = new UnsafeBuffer(ByteBuffer.allocateDirect(CentreFrameCodec.MAX_LENGTH));
    private final CentreFrameCodec codec = new CentreFrameCodec();

    private static SurfaceCenter.View view(boolean warm) {
        double[] center = new double[SurfaceCenter.KGRID.length];
        for (int i = 0; i < center.length; i++) center[i] = 0.2 + 0.01 * i / center.length;
        double[] lag = new double[BandCalibration.NBK];
        double[] loo = new double[BandCalibration.NBK];
        for (int i = 0; i < lag.length; i++) {
            lag[i] = 0.004 + i * 1e-4;
            loo[i] = 0.001 + i * 1e-5;
        }
        return new SurfaceCenter.View(1_796_000_000_000L, LocalDate.of(2026, 12, 21), 0.0466, 8650.5, center,
            new BandProfile(2.1, lag, loo), LocalDate.of(2026, 12, 14), warm, 640,
            new StrikeOffsets(new double[] {8500, 8600, 8700}, new double[] {0, 0.005, 0}));
    }

    @Test
    void aReadyFrameSurvivesTheWireExactly() {
        SurfaceCenter.View view = view(true);
        CentreFrame frame = new CentreFrame("PL612", "pl", CentreFrame.SCHEME, CentreFrame.Status.READY, 42,
            1_796_000_001_000L, view, 7, 33_300, 0.0025, 0.0003, 0.0021, 0.5, "");
        int length = codec.encode(frame, buffer, 0);
        assertTrue(length < CentreFrameCodec.MAX_LENGTH, "frame of " + length + " bytes");

        CentreFrame back = codec.decode(buffer, 0);
        assertEquals("PL612", back.chainId());
        assertEquals("pl", back.product());
        assertEquals(CentreFrame.SCHEME, back.scheme());
        assertEquals(CentreFrame.Status.READY, back.status());
        assertEquals(42, back.seq());
        assertEquals(7, back.adjustRevision());
        assertEquals(0.0021, back.spreadRef());
        SurfaceCenter.View got = back.view();
        assertEquals(view.atMs(), got.atMs());
        assertEquals(view.tradingDay(), got.tradingDay());
        assertEquals(view.seedDay(), got.seedDay());
        assertEquals(view.forward(), got.forward());
        assertEquals(view.tau(), got.tau());
        assertEquals(640, got.records());
        assertTrue(got.warm());
        assertArrayEquals(view.center(), got.center());
        assertArrayEquals(view.profile().sLag(), got.profile().sLag());
        assertArrayEquals(view.profile().sLoo(), got.profile().sLoo());
        assertEquals(2.1, got.profile().z());
        assertEquals(view.adjust(), back.view().adjust());
    }

    @Test
    void anUnsupportedChainCarriesItsReasonAndNoView() {
        CentreFrame frame = new CentreFrame("XX612", "xx", CentreFrame.SCHEME, CentreFrame.Status.UNSUPPORTED, 1,
            5, null, 0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0.5,
            "no research sessions for product xx — 无");
        codec.encode(frame, buffer, 0);
        CentreFrame back = codec.decode(buffer, 0);
        assertNull(back.view());
        assertEquals(CentreFrame.Status.UNSUPPORTED, back.status());
        // the field is ASCII: other characters arrive as '?', never as a broken message
        assertEquals("no research sessions for product xx ? ?", back.error());
        assertTrue(Double.isNaN(back.spreadRef()));
    }

    @Test
    void aWarmingFrameIsNotTradable() {
        CentreFrame frame = new CentreFrame("PL612", "pl", CentreFrame.SCHEME, CentreFrame.Status.WARMING, 1, 5,
            view(false), 0, 1, 1, 1, 1, 0.5, "");
        codec.encode(frame, buffer, 0);
        assertFalse(codec.decode(buffer, 0).view().warm());
    }

    @Test
    void statusAndViewMustAgree() {
        assertThrows(IllegalArgumentException.class, () -> new CentreFrame("PL612", "pl", CentreFrame.SCHEME,
            CentreFrame.Status.READY, 1, 5, null, 0, 1, 1, 1, 1, 0.5, ""));
        assertThrows(IllegalArgumentException.class, () -> new CentreFrame("PL612", "pl", CentreFrame.SCHEME,
            CentreFrame.Status.SEEDING, 1, 5, view(true), 0, 1, 1, 1, 1, 0.5, ""));
    }

    @Test
    void anotherMessageIsNotReadAsAFrame() {
        new StrategyPnlEncoder().wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder());
        assertNull(codec.decode(buffer, 0));
    }
}
