package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.runtime.panel.center.BandCalibration;
import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolRevEngineTest {
    private static final String FUT = "ag2702";
    private static final String CALL = "ag2702C8000";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);
    private static final LocalDate EXPIRY = LocalDate.of(2027, 1, 25);
    private static final double F = 8000;
    private static final double MULT = 15;
    private static final List<TradingSessions.Phase> SHFE_PHASES = List.of(
        new TradingSessions.Phase("DAY_AUCTION", LocalTime.of(8, 55), LocalTime.of(9, 0), true),
        new TradingSessions.Phase("DAY_AM", LocalTime.of(9, 0), LocalTime.of(10, 15), true),
        new TradingSessions.Phase("DAY_BREAK", LocalTime.of(10, 15), LocalTime.of(10, 30), false),
        new TradingSessions.Phase("DAY_LATE_AM", LocalTime.of(10, 30), LocalTime.of(11, 30), true),
        new TradingSessions.Phase("DAY_PM", LocalTime.of(13, 30), LocalTime.of(15, 0), true),
        new TradingSessions.Phase("NIGHT_AUCTION", LocalTime.of(20, 55), LocalTime.of(21, 0), true),
        new TradingSessions.Phase("NIGHT", LocalTime.of(21, 0), LocalTime.of(2, 30), true));

    private final List<String> alerts = new ArrayList<>();
    private CrossMatcher matcher;
    /** When set, the gateway refuses every order, as local risk does for a contract it does not know. */
    private boolean refuse;
    private VolRevEngine engine;
    private long t0;

    @Test
    void delayedFillUsesOnlyForwardAvailableAtExecution() {
        engine.onQuote(FUT, 7999, 8001, t0);
        engine.onQuote(CALL, 199, 201, t0 + 1);
        engine.onQuote(FUT, 8099, 8101, t0 + 5);
        assertEquals(ResearchIv.solve(200, 8000, 8000, 36.0 / 365, true),
            engine.fillIv(CALL, 200, t0 + 2), 1e-9);
        assertTrue(Double.isNaN(engine.fillIv(CALL, 200, t0 - 1)));
        assertTrue(Double.isNaN(engine.fillIv(CALL, 200, t0 + 70_000)));
        assertTrue(Double.isNaN(engine.fillIv(FUT, 8000, t0)));
    }

    @BeforeEach
    void setUp() {
        engine = engine("\"lotQty\":2,\"maxLotsPerContract\":2,\"warmupTicks\":0,\"maxLoss\":100");
        t0 = LocalDateTime.of(DAY, LocalTime.of(10, 0)).atZone(VolRevEngine.ZONE).toInstant().toEpochMilli();
    }

    private VolRevEngine engine(String extra) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = LocalDate.of(2026, 12, 1); d.isBefore(LocalDate.of(2027, 3, 1)); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() <= 5) days.add(d);
        }
        VolRevConfig config = VolRevConfig.parse("{\"volReversion\":{\"chains\":[{\"underlying\":\"" + FUT + "\"}],"
            + extra + "}}");
        matcher = new CrossMatcher(FUT, 0, 0);
        VolRevEngine built = new VolRevEngine("s1", config,
            List.of(new VolRevEngine.ChainSpec(FUT, "ag", EXPIRY, 1, MULT, MULT, SHFE_PHASES)),
            new TradingDayClock(days), new VolRevEngine.Orders() {
                @Override
                public long submit(OrderIntent intent) throws Exception {
                    if (refuse) throw new IllegalStateException("inactive or unknown instrument for local risk");
                    return matcher.submit(intent);
                }

                @Override
                public double alignPrice(String instrumentId, Side side, double price) {
                    return matcher.alignPrice(instrumentId, side, price);
                }
            }, (code, instrument, message) -> alerts.add(code));
        built.onCentreFrame(FUT, view(DAY), use(), at(DAY, 10, 0));
        return built;
    }

    private static SurfaceCenter.View view(LocalDate day) {
        double[] center = new double[SurfaceCenter.KGRID.length];
        Arrays.fill(center, 0.25);
        double[] zero = new double[BandCalibration.NBK];
        return new SurfaceCenter.View(0, day, tau(), F, center, new BandProfile(1, zero, zero), DAY, true, 100,
            StrikeOffsets.NONE);
    }

    private static VolRevEngine.CentreUse use() {
        return new VolRevEngine.CentreUse(FUT, 0, 1, 0);
    }

    @Test
    void theStatusReportSaysWhichCentreFrameEachChainIsPricedWith() {
        assertEquals(List.of(use()), engine.controlStatus(t0).centres());
        VolRevEngine.CentreUse adjusted = new VolRevEngine.CentreUse(FUT, 7, 42, t0);
        engine.onCentreFrame(FUT, view(DAY), adjusted, t0);
        // a frame with no view proves the service alive but does not change what is priced with
        engine.onCentreFrame(FUT, null, new VolRevEngine.CentreUse(FUT, 8, 43, t0 + 60_000), t0 + 60_000);
        assertEquals(List.of(adjusted), engine.controlStatus(t0 + 60_000).centres());
    }

    private static long at(LocalDate day, int hour, int minute) {
        return LocalDateTime.of(day, LocalTime.of(hour, minute)).atZone(VolRevEngine.ZONE)
            .toInstant().toEpochMilli();
    }

    private static double tau() {
        return (ChronoUnit.DAYS.between(DAY, EXPIRY) + 1) / 365.0;
    }

    private static double px(double iv) {
        return Math.round(OptionPricing.price(F, 8000, tau(), 0, iv, true));
    }

    /** The centre service is alive: it publishes a frame per chain every minute, view or not. */
    private boolean serviceUp = true;

    private void quote(String id, double bid, double ask, long at) {
        if (serviceUp) engine.onCentreFrame(FUT, null, use(), at);
        matcher.onQuote(id, bid, ask, at);
        engine.onQuote(id, bid, ask, at);
        matcher.drain(engine);
    }

    private void timer(long at) {
        if (serviceUp) engine.onCentreFrame(FUT, null, use(), at);
        engine.onTimer(at);
        matcher.drain(engine);
    }

    private void cheapCall(long at) {
        engine.onPoolAnchor(FUT, DAY, F);
        quote(FUT, F - 1, F + 1, at);
        quote(CALL, px(0.19), px(0.20), at);
    }

    @Test
    void entryUsesUnchangedOptionBookBeyondFiveMinutesWithFreshFutureAndCentre() {
        cheapCall(t0);
        long later = t0 + 301_000;
        quote(FUT, F - 1, F + 1, later);
        timer(later);
        assertEquals(2, engine.positions().get(CALL));
    }

    @Test
    void cheapAskBuysAtTheAskAndHedgesTheDelta() {
        cheapCall(t0);
        timer(t0);

        List<CrossMatcher.Fill> fills = matcher.fills();
        assertEquals(2, fills.size(), fills.toString());
        assertEquals(CALL, fills.get(0).instrumentId());
        assertEquals(Side.BUY, fills.get(0).side());
        assertEquals("OPEN", fills.get(0).offset());
        assertEquals(px(0.20), fills.get(0).price());
        assertEquals(2, fills.get(0).qty());
        // two ATM calls are about one futures lot of delta: sell one future to open
        assertEquals(FUT, fills.get(1).instrumentId());
        assertEquals(Side.SELL, fills.get(1).side());
        assertEquals("OPEN", fills.get(1).offset());
        assertEquals(1, fills.get(1).qty());
        assertEquals(2, engine.positions().get(CALL));
        assertEquals(-1, engine.positions().get(FUT));
    }

    /** An instant curve of {@code atm} plus {@code slope} per unit of ln(K/F), solved at a 2% rate. */
    private static InstantCurveFrame curve(double atm, double slope, long at) {
        double[] iv = new double[SurfaceCenter.KGRID.length];
        for (int i = 0; i < iv.length; i++) iv[i] = atm + slope * SurfaceCenter.KGRID[i];
        return new InstantCurveFrame(FUT, 1, at, at, F, tau(), 0.02, iv);
    }

    private static double bs(double forward, double iv) {
        return OptionPricing.price(forward, 8000, tau(), 0.02, iv, true);
    }

    @Test
    void optionsAreMarkedOnTheInstantCurveAndAtMidOnlyWithoutOne() {
        cheapCall(t0);
        timer(t0);
        double entry = px(0.20);
        double midMark = 0.5 * (px(0.19) + px(0.20));
        double midPnl = 2 * MULT * (midMark - entry);

        VolRevEngine.Totals before = engine.groupTotals(t0);
        assertEquals(1, before.offCurve());
        assertEquals(before.pnlMid(), before.pnl(), 1e-9);

        engine.onInstantCurve(curve(0.25, 0, t0), t0);
        VolRevEngine.Totals on = engine.groupTotals(t0);
        assertEquals(0, on.offCurve());
        assertTrue(on.marked());
        assertEquals(before.pnl(), on.pnlMid(), 1e-9);
        double onCurve = 2 * MULT * (bs(F, 0.25) - entry);
        assertEquals(onCurve - midPnl, on.pnl() - on.pnlMid(), 1e-6);

        // the service went quiet, or its last fit failed: back to mid, and counted
        long late = t0 + VolRevEngine.INSTANT_MAX_AGE_MS + 1;
        assertEquals(1, engine.groupTotals(late).offCurve());
        assertEquals(before.pnl(), engine.groupTotals(late).pnl(), 1e-9);
        engine.onInstantCurve(new InstantCurveFrame(FUT, 2, late, late, F, tau(), 0.02, new double[0]), late);
        assertEquals(1, engine.groupTotals(late).offCurve());
    }

    @Test
    void theStressTestIsTheStressedValueMinusTheCurrentOne() {
        cheapCall(t0);
        timer(t0);
        assertEquals("no instant C curve", engine.stress(new StressTest.Request("r", FUT, 0, 0, 0, 0, false), t0)
            .error().substring(0, 18));
        engine.onInstantCurve(curve(0.25, 0.4, t0), t0);

        StressTest.Result none = engine.stress(new StressTest.Request("r0", FUT, 0, 0, 0, 0, false), t0);
        assertEquals("", none.error());
        assertEquals(0, none.pnlChange(), 0);

        // vol only: the futures hedge does not move
        StressTest.Result vol = engine.stress(new StressTest.Request("r1", FUT, 0, 5, 3, 2, false), t0);
        assertEquals(2 * MULT * (bs(F, 0.30) - bs(F, 0.25)), vol.pnlChange(), 1e-6);

        // futures up 3%, the curve moves along: the strike is now at ln(K/F1)
        double up = F * 1.03;
        double lnk = Math.log(8000 / up);
        double x = lnk / 0.10;
        StressTest.Result moving = engine.stress(new StressTest.Request("r2", FUT, 3, 4, -1, 0.5, false), t0);
        double iv = 0.25 + 0.4 * lnk + (4 - x + 0.5 * x * x) / 100;
        double options = 2 * MULT * (bs(up, iv) - bs(F, 0.25));
        double futures = -1 * MULT * (up - F);
        assertEquals(2, moving.rows().size());
        assertEquals(options, moving.rows().get(0).pnlChange(), 1e-3);
        assertEquals(iv, moving.rows().get(0).ivStress(), 1e-6);
        assertEquals(futures, moving.rows().get(1).pnlChange(), 1e-6);
        assertEquals(options + futures, moving.pnlChange(), 1e-3);

        // sticky strike: the strike keeps today's vol
        StressTest.Result sticky = engine.stress(new StressTest.Request("r3", FUT, 3, 0, 0, 0, true), t0);
        assertEquals(0.25, sticky.rows().get(0).ivStress(), 1e-9);

        // outside the curve or floored: computed, and marked
        assertTrue(engine.stress(new StressTest.Request("r4", FUT, -30, 0, 0, 0, false), t0).rows().get(0).clamped());
        StressTest.Row floored = engine.stress(new StressTest.Request("r5", FUT, 0, -90, 0, 0, false), t0).rows().get(0);
        assertEquals(StressTest.MIN_IV, floored.ivStress());
        assertTrue(floored.clamped());

        assertFalse(engine.stress(new StressTest.Request("r6", "au2702", 0, 0, 0, 0, false), t0).error().isEmpty());
        // a stress test reads the position and changes nothing
        assertEquals(2, engine.positions().get(CALL));
        assertEquals(-1, engine.positions().get(FUT));
    }

    @Test
    void signalFiresOncePerCrossing() {
        cheapCall(t0);
        timer(t0);
        int fills = matcher.fills().size();
        timer(t0 + 1000);
        assertEquals(fills, matcher.fills().size());
    }

    @Test
    void aRefusedEntryLeavesTheCrossingArmedSoTheNextFrameTriesAgain() {
        refuse = true;
        cheapCall(t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());
        assertEquals(List.of("VOLREV_ORDER_REJECTED"), alerts);
        // signals are sampled every second: no retry, and no new alert, inside the minute
        timer(t0 + 30_000);
        assertEquals(List.of("VOLREV_ORDER_REJECTED"), alerts);
        // the refusal is fixed (the contract registered); the signal still holds a minute on
        refuse = false;
        timer(t0 + 60_000);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
        assertEquals(2, engine.positions().get(CALL));
    }

    @Test
    void revertedLotClosesAgainstItsOwnPositionAndBooksThePnl() {
        cheapCall(t0);
        timer(t0);
        double entry = px(0.20);
        long later = t0 + 31_000;
        quote(FUT, F - 1, F + 1, later);
        quote(CALL, px(0.26), px(0.27), later);
        timer(later);

        List<CrossMatcher.Fill> fills = matcher.fills();
        CrossMatcher.Fill exit = fills.get(2);
        assertEquals(CALL, exit.instrumentId());
        assertEquals(Side.SELL, exit.side());
        assertEquals("CLOSE", exit.offset());
        assertEquals(px(0.26), exit.price());
        // the futures hedge is bought back once the options are gone
        CrossMatcher.Fill unwind = fills.get(3);
        assertEquals(FUT, unwind.instrumentId());
        assertEquals(Side.BUY, unwind.side());
        assertEquals("CLOSE", unwind.offset());
        assertTrue(engine.positions().isEmpty(), engine.positions().toString());
        VolRevEngine.Totals totals = engine.groupTotals(later);
        double optionPnl = (px(0.26) - entry) * 2 * MULT;
        double futuresPnl = ((F - 1) - (F + 1)) * MULT;
        assertEquals(optionPnl + futuresPnl, totals.realized(), 1e-6);
    }

    @Test
    void unfilledEntryIsRetriedOnTheContractsNextTick() {
        engine.onPoolAnchor(FUT, DAY, F);
        quote(FUT, F - 1, F + 1, t0);
        // the engine sees a cheap ask the matcher does not have: the FAK is cancelled
        engine.onQuote(CALL, px(0.19), px(0.20), t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());

        quote(CALL, px(0.19), px(0.20), t0 + 500);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
        assertEquals(2, matcher.fills().get(0).qty());
    }

    @Test
    void retryIsDroppedWhenTheSignalIsGone() {
        engine.onPoolAnchor(FUT, DAY, F);
        quote(FUT, F - 1, F + 1, t0);
        engine.onQuote(CALL, px(0.19), px(0.20), t0);
        timer(t0);
        quote(CALL, px(0.24), px(0.25), t0 + 500);
        assertTrue(matcher.fills().isEmpty());
    }

    @Test
    void noPoolAnchorMeansNoNewPositions() {
        quote(FUT, F - 1, F + 1, t0);
        quote(CALL, px(0.19), px(0.20), t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());
        assertTrue(alerts.contains("VOLREV_NO_POOL"), alerts.toString());
    }

    @Test
    void lossAlertFiresOncePerCrossing() {
        cheapCall(t0);
        timer(t0);
        quote(CALL, px(0.10), px(0.11), t0 + 1000);
        timer(t0 + 1000);
        timer(t0 + 2000);
        assertEquals(1, alerts.stream().filter("VOLREV_MAX_LOSS"::equals).count(), alerts.toString());
        assertTrue(engine.lossLatched());
    }

    @Test
    void stateSurvivesARestart() {
        cheapCall(t0);
        timer(t0);
        VolRevEngine.State state = engine.snapshot();

        VolRevEngine restarted = engine("\"lotQty\":2,\"maxLotsPerContract\":2,\"warmupTicks\":0");
        restarted.restore(state);
        assertEquals(engine.positions(), restarted.positions());
        assertEquals(engine.groupTotals(t0).realized(), restarted.groupTotals(t0).realized(), 1e-9);
    }

    @Test
    void openOrCloseFollowsTheStrategysOwnPosition() {
        assertEquals("OPEN", VolRevEngine.offset(0, +1));
        assertEquals("OPEN", VolRevEngine.offset(0, -1));
        assertEquals("OPEN", VolRevEngine.offset(2, +1));
        assertEquals("CLOSE", VolRevEngine.offset(2, -1));
        assertEquals("CLOSE", VolRevEngine.offset(-1, +1));
        assertFalse("CLOSE".equals(VolRevEngine.offset(-1, -1)));
    }

    @Test
    void robustHalfSpreadOnlyLowersOutliers() {
        double[] x = {-0.2, -0.1, 0.0, 0.1, 0.2};
        double[] hs = {0.01, 0.01, 0.2, 0.01, 0.012};
        double[] out = HalfSpread.robust(x, hs, 0.10);
        assertEquals(0.01, out[2], 1e-12);   // the dirty strike takes its neighbours' level
        assertEquals(0.011, out[4], 1e-12);  // median of 0.01 and itself
        assertEquals(0.01, out[0], 1e-12);   // never raised
    }

    @Test
    void theCentreOfThePreviousDayIsNotTradedOn() {
        LocalDate next = DAY.plusDays(1);
        long t1 = at(next, 10, 0);
        engine.onPoolAnchor(FUT, next, F);
        quote(FUT, F - 1, F + 1, t1);
        quote(CALL, px(0.19), px(0.20), t1);
        timer(t1);
        assertTrue(matcher.fills().isEmpty(), "yesterday's centre must not trigger");

        engine.onCentreFrame(FUT, view(next), use(), t1 + 1000);
        timer(t1 + 1000);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
    }

    @Test
    void aQuoteOfThePreviousSessionNeverClosesALot() {
        cheapCall(t0);
        timer(t0);
        // the call trades rich at the close: on the book of the old session only
        quote(CALL, px(0.26), px(0.27), t0 + 1000);
        matcher.fills().clear();

        LocalDate next = DAY.plusDays(1);
        long t1 = at(next, 9, 0);
        engine.onPoolAnchor(FUT, next, F);
        engine.onCentreFrame(FUT, view(next), use(), t1);
        matcher.newSession();
        quote(FUT, F - 1, F + 1, t1);
        timer(t1 + 31_000);
        assertTrue(matcher.fills().stream().noneMatch(fill -> fill.instrumentId().equals(CALL)),
            matcher.fills().toString());

        quote(FUT, F - 1, F + 1, t1 + 40_000);
        quote(CALL, px(0.26), px(0.27), t1 + 40_000);
        timer(t1 + 61_000);
        assertTrue(matcher.fills().stream().anyMatch(fill -> fill.instrumentId().equals(CALL)
            && "CLOSE".equals(fill.offset())), matcher.fills().toString());
    }

    @Test
    void aWideBookIsExitedOnTheNextAcceptableQuote() {
        cheapCall(t0);
        timer(t0);
        matcher.fills().clear();
        // rich but 40 % wide: no exit at the 30 s check
        quote(CALL, px(0.20), px(0.33), t0 + 20_000);
        timer(t0 + 31_000);
        assertTrue(matcher.fills().isEmpty());
        // the next acceptable quote is checked at once, not 30 s later
        quote(CALL, px(0.26), px(0.27), t0 + 33_000);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
        assertEquals("CLOSE", matcher.fills().get(0).offset());
    }

    @Test
    void researchIvSolvesAndGivesUpBelowIntrinsic() {
        double price = OptionPricing.price(F, 8200, tau(), 0, 0.27, false);
        assertEquals(0.27, ResearchIv.solve(price, F, 8200, tau(), false), 1e-6);
        assertTrue(Double.isNaN(ResearchIv.solve(150, F, 8200, tau(), false)), "price below intrinsic 200");
        assertEquals(0.5, ResearchIv.cdf(0), 1e-7);
        assertEquals(1.1175989e-5, ResearchIv.cdf(-4.24), 1.1175989e-5 * 1e-6); // relative, left tail
    }

    @Test
    void waitsOneMinuteAfterABreakThenFiresTheSignalThatStillHolds() {
        long breakEnd = at(DAY, 10, 30);
        cheapCall(breakEnd + 30_000);
        timer(breakEnd + 30_000);
        assertEquals(0, matcher.fills().size(), "no order in the first minute after 10:30");

        quote(FUT, F - 1, F + 1, breakEnd + 59_000);
        timer(breakEnd + 60_000);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
        assertEquals("OPEN", matcher.fills().get(0).offset());
    }

    @Test
    void noOrderOutsideContinuousTrading() {
        long lunch = at(DAY, 12, 0);
        cheapCall(lunch);
        timer(lunch);
        assertEquals(0, matcher.fills().size());
    }

    @Test
    void anExitDueInTheOpeningDelayIsCheckedWhenItEnds() {
        cheapCall(t0);
        timer(t0);
        int opened = matcher.fills().size();
        long pm = at(DAY, 13, 30);
        quote(FUT, F - 1, F + 1, pm + 10_000);
        quote(CALL, px(0.26), px(0.27), pm + 10_000);
        timer(pm + 10_000);
        assertEquals(opened, matcher.fills().size(), "reverted, but still inside the delay");

        quote(FUT, F - 1, F + 1, pm + 59_000);
        timer(pm + 60_000);
        CrossMatcher.Fill exit = matcher.fills().get(opened);
        assertEquals(CALL, exit.instrumentId());
        assertEquals("CLOSE", exit.offset());
    }

    @Test
    void aZeroDelayTradesFromThePhaseStart() {
        engine = engine("\"lotQty\":2,\"maxLotsPerContract\":2,\"warmupTicks\":0,\"phaseStartDelaySec\":0");
        long breakEnd = at(DAY, 10, 30);
        cheapCall(breakEnd + 1_000);
        timer(breakEnd + 1_000);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
    }

    // ------------------------------------------------------------------ per-contract controls (doc 33 §3)

    private static LegControl.Controls controls(long revision, String id, LegControl control) {
        return new LegControl.Controls(revision, Map.of(id, control));
    }

    private static LegControl control(LegControl.Mode mode) {
        return new LegControl(mode, null, null, 1.0);
    }

    @Test
    void haltedContractDoesNotOpenAndReportsWhy() {
        engine.onLegControls(controls(1, CALL, control(LegControl.Mode.HALT)));
        cheapCall(t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());
        VolRevEngine.ControlStatus status = engine.controlStatus(t0);
        assertEquals(1, status.appliedRevision());
        VolRevEngine.LegStatus leg = status.legs().stream().filter(row -> row.instrumentId().equals(CALL))
            .findFirst().orElseThrow();
        assertEquals("HALT", leg.mode());
        assertEquals("HALTED", leg.block());
        // the frame still measured the deviation, so the desk sees why it would have traded
        assertTrue(leg.excessBuy() != null && leg.excessBuy() > 0, String.valueOf(leg.excessBuy()));
    }

    @Test
    void haltStopsExitsButTheLotsStayHedged() {
        cheapCall(t0);
        timer(t0);
        assertEquals(-1, engine.positions().get(FUT));
        engine.onLegControls(controls(1, CALL, control(LegControl.Mode.HALT)));
        long later = t0 + 31_000;
        quote(FUT, F - 1, F + 1, later);
        quote(CALL, px(0.26), px(0.27), later);
        timer(later);
        // reverted, but halted: no exit, and the futures hedge stays on
        assertEquals(2, engine.positions().get(CALL));
        assertEquals(-1, engine.positions().get(FUT));
        // back to ACTIVE: the next check closes it
        engine.onLegControls(new LegControl.Controls(2, Map.of()));
        timer(later + 31_000);
        assertFalse(engine.positions().containsKey(CALL), engine.positions().toString());
    }

    @Test
    void closeOnlyClosesButDoesNotOpen() {
        cheapCall(t0);
        timer(t0);
        engine.onLegControls(controls(1, CALL, control(LegControl.Mode.CLOSE_ONLY)));
        long later = t0 + 31_000;
        quote(FUT, F - 1, F + 1, later);
        quote(CALL, px(0.26), px(0.27), later);
        timer(later);
        assertFalse(engine.positions().containsKey(CALL), engine.positions().toString());
        // cheap again: the gate re-armed on the way up, but CLOSE_ONLY opens nothing
        int fills = matcher.fills().size();
        quote(CALL, px(0.19), px(0.20), later + 1_000);
        timer(later + 1_000);
        assertEquals(fills, matcher.fills().size());
    }

    @Test
    void flattenClosesAtTheOppositePriceWithoutWaitingForReversion() {
        cheapCall(t0);
        timer(t0);
        engine.onLegControls(controls(1, CALL, control(LegControl.Mode.FLATTEN)));
        matcher.drain(engine);
        // still cheap (no reversion): FLATTEN sells at the bid anyway
        assertFalse(engine.positions().containsKey(CALL), engine.positions().toString());
        CrossMatcher.Fill exit = matcher.fills().get(2);
        assertEquals(Side.SELL, exit.side());
        assertEquals(px(0.19), exit.price());
        assertEquals("CLOSE", exit.offset());
        assertEquals("FLATTENED", engine.controlStatus(t0 + 1).legs().stream()
            .filter(row -> row.instrumentId().equals(CALL)).findFirst().orElseThrow().block());
    }

    @Test
    void contractLotsOverrideTheVersion() {
        engine.onLegControls(controls(1, CALL, new LegControl(LegControl.Mode.ACTIVE, 1, 1, 1.0)));
        cheapCall(t0);
        timer(t0);
        assertEquals(1, engine.positions().get(CALL));
        assertEquals("LOTS_FULL", engine.controlStatus(t0).legs().stream()
            .filter(row -> row.instrumentId().equals(CALL)).findFirst().orElseThrow().block());
    }

    @Test
    void aWiderBandNeedsALargerDeviation() {
        engine.onLegControls(controls(1, CALL, new LegControl(LegControl.Mode.ACTIVE, null, null, 50.0)));
        cheapCall(t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());
    }

    @Test
    void aContractOutsideTheChainsIsRejectedAndTheRestApplies() {
        engine.onLegControls(new LegControl.Controls(3, Map.of(
            "au2702C600", control(LegControl.Mode.HALT), CALL, control(LegControl.Mode.HALT))));
        VolRevEngine.ControlStatus status = engine.controlStatus(t0);
        assertEquals(3, status.appliedRevision());
        assertEquals(1, status.rejected().size());
        assertEquals("au2702C600", status.rejected().get(0).instrumentId());
        assertTrue(alerts.contains("VOLREV_CONTROL_REJECTED"), alerts.toString());
        cheapCall(t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());
    }

    @Test
    void controlsSurviveARestart() {
        engine.onLegControls(controls(4, CALL, control(LegControl.Mode.HALT)));
        VolRevEngine.State state = engine.snapshot();
        VolRevEngine restarted = engine("\"lotQty\":2,\"maxLotsPerContract\":2,\"warmupTicks\":0,\"maxLoss\":100");
        restarted.restore(state);
        engine = restarted;
        assertEquals(4, engine.controlRevision());
        cheapCall(t0);
        timer(t0);
        assertTrue(matcher.fills().isEmpty());
    }

    // ------------------------------------------------------------------ centre service liveness (doc 33 §4.3)

    @Test
    void aSilentCentreServiceStopsOpensAfterThreeMinutesAndAlertsOnce() {
        // the last frame came at t0, in setUp; then nothing for just over three minutes
        serviceUp = false;
        long late = t0 + 181_000;
        cheapCall(late);
        timer(late);
        assertTrue(matcher.fills().isEmpty(), matcher.fills().toString());
        assertEquals(1, alerts.stream().filter("VOLREV_CENTRE_STALE"::equals).count(), alerts.toString());
        timer(late + 1_000);
        assertEquals(1, alerts.stream().filter("VOLREV_CENTRE_STALE"::equals).count(), alerts.toString());
        assertEquals("CENTRE_STALE", engine.controlStatus(late).legs().stream()
            .filter(row -> row.instrumentId().equals(CALL)).findFirst().orElseThrow().block());
        // the service is back: the next frame opens again
        serviceUp = true;
        timer(late + 2_000);
        assertEquals(CALL, matcher.fills().get(0).instrumentId());
    }

    @Test
    void theCentreServiceStoppingAfterTheCloseRaisesNoAlert() {
        serviceUp = false;
        // the last frame at t0 (10:00); the service stops with the feed after the day session
        long evening = at(DAY, 16, 0);
        timer(evening);
        timer(at(DAY, 19, 0));
        assertEquals(0, alerts.stream().filter("VOLREV_CENTRE_STALE"::equals).count(), alerts.toString());
    }

    @Test
    void exitChecksGoOnWhileTheCentreIsLessThanTenMinutesOld() {
        cheapCall(t0);
        timer(t0);
        assertEquals(2, engine.positions().get(CALL));
        serviceUp = false;
        long five = t0 + 300_000;
        quote(FUT, F - 1, F + 1, five);
        quote(CALL, px(0.26), px(0.27), five);
        timer(five);
        assertFalse(engine.positions().containsKey(CALL), engine.positions().toString());
    }

    @Test
    void exitChecksStopOnceTheCentreIsTenMinutesOld() {
        cheapCall(t0);
        timer(t0);
        serviceUp = false;
        long eleven = t0 + 660_000;
        quote(FUT, F - 1, F + 1, eleven);
        quote(CALL, px(0.26), px(0.27), eleven);
        timer(eleven);
        assertEquals(2, engine.positions().get(CALL));
    }
}
