package com.quantlink.fin.runner.panel;

import com.quantlink.fin.runner.centre.InstantCurveFrame;
import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.runner.centre.CentreAdjustment;
import com.quantlink.fin.runner.centre.CentreFrame;
import com.quantlink.fin.runtime.panel.center.CenterBand;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.runner.centre.CentreFrameCodec;
import com.quantlink.fin.runtime.panel.center.IvPrior;
import org.agrona.concurrent.UnsafeBuffer;
import com.quantlink.fin.runtime.panel.fit.InstantCurve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

class OptionPanelEngineTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** A Tuesday afternoon, inside continuous trading. */
    private static final long T0 = ZonedDateTime.of(2026, 12, 8, 14, 0, 0, 0, ZONE).toInstant().toEpochMilli();
    private static final long FEED_LOST_MS = 5_000;
    private static final int TRADING_DAY = 20261208;
    /** SHFE silver options move in steps of 0.5. */
    private static final double AG_TICK = 0.5;

    private static final List<TradingSessions.Phase> SHFE_METAL = List.of(
        new TradingSessions.Phase("DAY_AUCTION", LocalTime.of(8, 55), LocalTime.of(9, 0), true),
        new TradingSessions.Phase("DAY_AM", LocalTime.of(9, 0), LocalTime.of(10, 15), true),
        new TradingSessions.Phase("DAY_BREAK", LocalTime.of(10, 15), LocalTime.of(10, 30), false),
        new TradingSessions.Phase("DAY_LATE_AM", LocalTime.of(10, 30), LocalTime.of(11, 30), true),
        new TradingSessions.Phase("DAY_PM", LocalTime.of(13, 30), LocalTime.of(15, 0), true),
        new TradingSessions.Phase("NIGHT_AUCTION", LocalTime.of(20, 55), LocalTime.of(21, 0), true),
        new TradingSessions.Phase("NIGHT", LocalTime.of(21, 0), LocalTime.of(2, 30), true));

    private static Map<String, OptionPanelModel.Terms> terms(String underlying, double... strikes) {
        Map<String, OptionPanelModel.Terms> out = new LinkedHashMap<>();
        for (double strike : strikes) {
            String code = strike == Math.rint(strike) ? String.valueOf((long) strike) : String.valueOf(strike);
            out.put(underlying + "C" + code, new OptionPanelModel.Terms(underlying + "C" + code, true, strike));
            out.put(underlying + "P" + code, new OptionPanelModel.Terms(underlying + "P" + code, false, strike));
        }
        return out;
    }

    private static OptionQuote quote(double bid, int bidQty, double ask, int askQty, long eventMs) {
        return new OptionQuote(bid, bidQty, ask, askQty, 0, 100, 50, 0, 0, eventMs, TRADING_DAY, 0);
    }

    private static OptionQuote quote(double bid, int bidQty, double ask, int askQty, long eventMs, long volume) {
        return new OptionQuote(bid, bidQty, ask, askQty, 0, volume, 50, 0, 0, eventMs, TRADING_DAY, 0);
    }

    /** Silver with three strikes, started at {@code T0}; fed is up unless a test says otherwise. */
    private OptionPanelEngine engine(long startedAt) {
        OptionPanelEngine engine = new OptionPanelEngine(
            List.of(new OptionPanelEngine.ChainSpec("ag2702", terms("ag2702", 10900, 11000, 11100),
                LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS, AG_TICK)),
            0.02, Set.of(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 10)), startedAt);
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, startedAt);
        return engine;
    }

    /** Futures at 10937/10938 and a call at 11000 quoted 800 x 805, as Redis holds them at {@code T0}. */
    private Map<String, OptionQuote> snapshot(long atMs) {
        Map<String, OptionQuote> records = new LinkedHashMap<>();
        records.put("ag2702", quote(10937, 6, 10938, 1, atMs));
        records.put("ag2702C10900", quote(900, 2, 905, 3, atMs));
        records.put("ag2702C11000", quote(800, 2, 805, 3, atMs));
        records.put("ag2702C11100", quote(700, 2, 705, 3, atMs));
        records.put("ag2702P11000", quote(40, 5, 42, 5, atMs));
        return records;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> chain(List<Map<String, Object>> snapshot) {
        return snapshot.get(0);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> options(Map<String, Object> chain) {
        return (List<Map<String, Object>>) chain.get("options");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> option(Map<String, Object> chain, String instrumentId) {
        return options(chain).stream()
            .filter(row -> instrumentId.equals(row.get("instrumentId"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> alarms(Map<String, Object> chain) {
        return (List<Map<String, Object>>) chain.get("alarms");
    }

    private static List<String> alarmCodes(Map<String, Object> chain) {
        return alarms(chain).stream().map(alarm -> String.valueOf(alarm.get("code"))).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> bootstrap(Map<String, Object> chain) {
        return (Map<String, Object>) chain.get("bootstrap");
    }

    @Test
    void theSnapshotValuesEveryOptionOnceAgainstTheFuturesMid() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        Map<String, Object> chain = chain(engine.snapshot(T0));

        // one full-chain valuation for the futures, then one row per option
        assertEquals(1, engine.chainValuations());
        assertEquals(4, engine.solvedRows());
        assertEquals(4, options(chain).size());
        Map<String, Object> call = option(chain, "ag2702C11000");
        assertEquals(800.0, call.get("bid"));
        assertEquals(2, call.get("bidQty"));
        assertEquals(805.0, call.get("ask"));
        assertNotNull(call.get("bidVol"));
        assertNotNull(call.get("askVol"));
        assertTrue((Double) call.get("askVol") > (Double) call.get("bidVol"));
        assertEquals(false, call.get("crossed"));
        // terms order is the display order, and only quoted options are listed
        assertEquals(List.of("ag2702C10900", "ag2702C11000", "ag2702P11000", "ag2702C11100"),
            options(chain).stream().map(row -> row.get("instrumentId")).toList());
        Map<String, Object> futures = (Map<String, Object>) chain.get("futures");
        assertEquals(10937.5, futures.get("mid"));
        assertEquals(0L, futures.get("ageMs"));
        assertEquals(20261208, chain.get("tradingDay"));
        assertEquals("2027-01-25", chain.get("expiryDate"));
        assertTrue((Boolean) chain.get("expectedTicks"));
    }

    @Test
    void aFuturesPushThatKeepsTheMidDoesNotRevalueTheChain() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        long valued = engine.solvedRows();

        // the spread narrows by one tick on each side: the mid stays 10937.5
        engine.onQuote("ag2702", quote(10938, 6, 10937, 1, T0 + 500), false, T0 + 500);
        engine.onQuote("ag2702", quote(10937, 9, 10938, 4, T0 + 900), false, T0 + 900);
        assertEquals(valued, engine.solvedRows());
        assertEquals(1, engine.chainValuations());
        // the futures row still shows the latest lots
        Map<String, Object> futures = (Map<String, Object>) chain(engine.snapshot(T0 + 900)).get("futures");
        assertEquals(9, futures.get("bidQty"));
        assertEquals(4, futures.get("askQty"));
    }

    @Test
    void aFuturesPushThatMovesTheMidRevaluesTheWholeChain() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        Double before = (Double) option(chain(engine.snapshot(T0)), "ag2702C11000").get("bidVol");

        engine.onQuote("ag2702", quote(10938, 6, 10939, 1, T0 + 500), false, T0 + 500);
        assertEquals(2, engine.chainValuations());
        assertEquals(8, engine.solvedRows());
        Double after = (Double) option(chain(engine.snapshot(T0 + 500)), "ag2702C11000").get("bidVol");
        // the call is worth more against a higher forward, so its implied vol is lower
        assertTrue(after < before);
    }

    @Test
    void anOptionPushThatMovesItsPricesRevaluesOnlyThatOption() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        Map<String, Object> before = chain(engine.snapshot(T0));

        engine.onQuote("ag2702C11000", quote(802, 2, 806, 3, T0 + 300), false, T0 + 300);
        assertEquals(5, engine.solvedRows());
        assertEquals(1, engine.chainValuations());
        Map<String, Object> after = chain(engine.snapshot(T0 + 300));
        assertEquals(802.0, option(after, "ag2702C11000").get("bid"));
        assertEquals(option(before, "ag2702C10900").get("bidVol"), option(after, "ag2702C10900").get("bidVol"));
        assertEquals(option(before, "ag2702P11000").get("askVol"), option(after, "ag2702P11000").get("askVol"));
    }

    @Test
    void anOptionPushThatOnlyMovesLotsOrVolumeSolvesNothing() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        Object vols = option(chain(engine.snapshot(T0)), "ag2702C11000").get("bidVol");

        engine.onQuote("ag2702C11000", quote(800, 9, 805, 1, T0 + 300, 120), false, T0 + 300);
        assertEquals(4, engine.solvedRows());
        Map<String, Object> row = option(chain(engine.snapshot(T0 + 300)), "ag2702C11000");
        assertEquals(vols, row.get("bidVol"));
        assertEquals(9, row.get("bidQty"));
        assertEquals(1, row.get("askQty"));
        assertEquals(120L, row.get("volume"));
        assertEquals(T0 + 300, row.get("eventTimeMs"));
        assertEquals(0L, row.get("ageMs"));
    }

    @Test
    void anOptionSideThatLosesItsLastLotLosesItsVol() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        assertNotNull(option(chain(engine.snapshot(T0)), "ag2702C11000").get("bidVol"));

        // the bid price field is unchanged but nobody bids any more
        engine.onQuote("ag2702C11000", quote(800, 0, 805, 3, T0 + 300), false, T0 + 300);
        Map<String, Object> row = option(chain(engine.snapshot(T0 + 300)), "ag2702C11000");
        assertNull(row.get("bid"));
        assertNull(row.get("bidVol"));
        assertNotNull(row.get("askVol"));
    }

    @Test
    void aCrossedQuoteIsShownAsItIs() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        engine.onQuote("ag2702C11000", quote(900, 2, 800, 3, T0 + 300), false, T0 + 300);
        Map<String, Object> row = option(chain(engine.snapshot(T0 + 300)), "ag2702C11000");
        assertEquals(900.0, row.get("bid"));
        assertEquals(800.0, row.get("ask"));
        assertEquals(true, row.get("crossed"));
        assertEquals(4, options(chain(engine.snapshot(T0 + 300))).size());
    }

    @Test
    void theQuoteCentersCachedStatesCannotReplaceANewerSnapshot() {
        OptionPanelEngine engine = engine(T0);
        // Redis holds the book as of T0 - 2 s
        engine.onBootstrap(snapshot(T0 - 2_000), 3, T0);
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, T0);

        // the quote center's cache for one contract is older: Redis wins
        engine.onQuote("ag2702C10900", quote(890, 2, 895, 3, T0 - 60_000), true, T0 + 10);
        // for another it is the same book: nothing to choose
        engine.onQuote("ag2702C11000", quote(800, 2, 805, 3, T0 - 2_000), true, T0 + 10);
        // for a third the quote center saw a trade after the snapshot: it is newer and wins
        engine.onQuote("ag2702P11000", quote(41, 5, 43, 5, T0 - 500), true, T0 + 10);
        // and one contract has no Redis record at all
        engine.onQuote("ag2702P10900", quote(60, 1, 62, 1, T0 - 100), true, T0 + 10);

        assertEquals(900.0, engine.quote("ag2702C10900").bid());
        Map<String, Object> chain = chain(engine.snapshot(T0 + 10));
        Map<String, Object> bootstrap = bootstrap(chain);
        assertEquals(5, bootstrap.get("redisContracts"));
        assertEquals(1, bootstrap.get("redisKept"));
        assertEquals(1, bootstrap.get("feedNewer"));
        assertEquals(1, bootstrap.get("sameBook"));
        assertEquals(1, bootstrap.get("onlyFeed"));
        assertEquals(900.0, option(chain, "ag2702C10900").get("bid"));
        assertEquals(41.0, option(chain, "ag2702P11000").get("bid"));
        assertNotNull(option(chain, "ag2702P10900").get("bidVol"));
    }

    @Test
    void anOutOfOrderPushCannotMoveTheBookBackwards() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        engine.onQuote("ag2702C11000", quote(802, 2, 806, 3, T0 + 900), false, T0 + 900);
        engine.onQuote("ag2702C11000", quote(799, 2, 804, 3, T0 + 400), false, T0 + 950);
        assertEquals(802.0, engine.quote("ag2702C11000").bid());
        assertEquals(5, engine.solvedRows());
    }

    @Test
    void theVersionMovesOnlyWhenSomethingShownChanges() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        Map<String, Object> firstChain = chain(engine.snapshot(T0));
        long first = engine.version();
        assertEquals(first, firstChain.get("version"));

        // ages grow with the clock, but nothing shown changed
        Map<String, Object> later = chain(engine.snapshot(T0 + 2_000));
        assertEquals(first, engine.version());
        assertEquals(2_000L, later.get("futures") instanceof Map<?, ?> futures ? futures.get("ageMs") : null);

        engine.onQuote("ag2702C11000", quote(802, 2, 806, 3, T0 + 2_100), false, T0 + 2_100);
        chain(engine.snapshot(T0 + 2_100));
        assertEquals(first + 1, engine.version());
        chain(engine.snapshot(T0 + 2_600));
        assertEquals(first + 1, engine.version());
    }

    @Test
    void aSilentFuturesRaisesAFeedLostAlarmOnlyWhileTicksAreExpected() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        assertTrue(alarmCodes(chain(engine.snapshot(T0 + 4_999))).isEmpty());

        List<String> codes = alarmCodes(chain(engine.snapshot(T0 + FEED_LOST_MS)));
        assertEquals(List.of(OptionPanelEngine.FUTURES_FEED_LOST), codes);
        Map<String, Object> alarm = alarms(chain(engine.snapshot(T0 + FEED_LOST_MS))).get(0);
        assertEquals("ag2702", alarm.get("chainId"));
        assertEquals(FEED_LOST_MS, alarm.get("silentMs"));

        // the next futures push clears it
        engine.onQuote("ag2702", quote(10937, 6, 10938, 1, T0 + 5_100), false, T0 + 5_100);
        assertTrue(alarmCodes(chain(engine.snapshot(T0 + 5_100))).isEmpty());
    }

    @Test
    void silenceOutsideContinuousTradingIsNotAFault() {
        // started at 14:59:55; the market closes at 15:00 and nothing is expected afterwards
        long close = ZonedDateTime.of(2026, 12, 8, 14, 59, 55, 0, ZONE).toInstant().toEpochMilli();
        OptionPanelEngine engine = engine(close);
        engine.onBootstrap(snapshot(close), 4, close);
        engine.onQuote("ag2702", quote(10937, 6, 10938, 1, close), false, close);

        Map<String, Object> afterClose = chain(engine.snapshot(close + 120_000));
        assertEquals(false, afterClose.get("expectedTicks"));
        assertTrue(alarmCodes(afterClose).isEmpty());

        // the same at lunch: started at 11:29:59, silent through the break and the first seconds after 13:30
        long lunch = ZonedDateTime.of(2026, 12, 8, 11, 29, 59, 0, ZONE).toInstant().toEpochMilli();
        OptionPanelEngine atLunch = engine(lunch);
        atLunch.onBootstrap(snapshot(lunch), 4, lunch);
        long reopen = ZonedDateTime.of(2026, 12, 8, 13, 30, 0, 0, ZONE).toInstant().toEpochMilli();
        assertTrue(alarmCodes(chain(atLunch.snapshot(reopen + 4_999))).isEmpty());
        assertEquals(List.of(OptionPanelEngine.FUTURES_FEED_LOST),
            alarmCodes(chain(atLunch.snapshot(reopen + FEED_LOST_MS))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aDownFeedIsReportedWithItsReason() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        engine.onFeed(QuoteCenterFeed.State.DOWN, "connection reset", 1, T0 + 1_000);
        Map<String, Object> down = chain(engine.snapshot(T0 + 60_000));
        assertEquals(List.of(OptionPanelEngine.FEED_DISCONNECTED), alarmCodes(down));
        assertEquals("connection reset", alarms(down).get(0).get("detail"));
        assertEquals("DOWN", ((Map<String, Object>) down.get("feed")).get("state"));

        engine.onFeed(QuoteCenterFeed.State.UP, "", 2, T0 + 61_000);
        engine.onQuote("ag2702", quote(10937, 6, 10938, 1, T0 + 61_000), false, T0 + 61_000);
        Map<String, Object> up = chain(engine.snapshot(T0 + 61_000));
        assertTrue(alarmCodes(up).isEmpty());
        assertEquals(2, ((Map<String, Object>) up.get("feed")).get("sessions"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aDownFeedIsOneAlarmNotAFeedLostPerChain() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        engine.onFeed(QuoteCenterFeed.State.DOWN, "connection reset", 1, T0 + 1_000);
        // long past the feed-loss threshold: the disconnect is the one thing to report
        Map<String, Object> chain = chain(engine.snapshot(T0 + 60_000));
        assertEquals(List.of(OptionPanelEngine.FEED_DISCONNECTED), alarmCodes(chain));
        // and the last known quotes are kept, not blanked
        assertEquals(4, options(chain).size());
        assertEquals(10937.0, ((Map<String, Object>) chain.get("futures")).get("bid"));
    }

    @Test
    void aFailedSnapshotIsReportedAndDoesNotEraseWhatThePanelHas() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        engine.onBootstrapFailure("redis: connection refused", T0 + 1_000);
        Map<String, Object> chain = chain(engine.snapshot(T0 + 1_000));
        assertEquals(List.of(OptionPanelEngine.REDIS_BOOTSTRAP_FAILED), alarmCodes(chain));
        assertEquals(4, options(chain).size());
        assertEquals("redis: connection refused", bootstrap(chain).get("error"));
    }

    @Test
    void aQuoteFromAnEarlierDayIsShownWithItsOwnDay() {
        // a thinly traded contract can sit a day behind its futures; its book is
        // still the last known one, so it is shown rather than blanked
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);

        OptionQuote yesterday = new OptionQuote(700, 9, 705, 9, 0, 0, 0, 0, 0,
            T0 + 5_000, 20261207, 0);
        engine.onQuote("ag2702C11100", yesterday, false, T0 + 5_000);
        assertEquals(700.0, engine.quote("ag2702C11100").bid());
        assertEquals(9, engine.quote("ag2702C11100").bidQty());
        assertEquals(20261207, engine.quote("ag2702C11100").tradingDay());
        // the prices are unchanged, so nothing is revalued: only the day moved
        assertEquals(4, engine.solvedRows());
    }

    @Test
    void beforeTheNightSessionOpensTheClosingStateIsKeptNotThrownAway() {
        // 20:15: the night session has not started, the cache still holds today's close
        long evening = ZonedDateTime.of(2026, 12, 8, 20, 15, 0, 0, ZONE).toInstant().toEpochMilli();
        OptionPanelEngine engine = engine(evening);
        engine.onBootstrap(snapshot(evening - 5 * 3_600_000L), 3, evening);
        Map<String, Object> chain = chain(engine.snapshot(evening));
        // the book is the last known one, so the panel is not blank all evening
        assertEquals(4, options(chain).size());
        assertEquals(10937.0, ((Map<String, Object>) chain.get("futures")).get("bid"));
        assertEquals(20261208, chain.get("tradingDay"));
        // and the night session is not yet producing ticks, so no feed-loss alarm
        assertEquals(false, chain.get("expectedTicks"));
        assertTrue(alarmCodes(chain).isEmpty());
    }

    @Test
    void theLastClosingStateIsShownBeforeTheSessionOpens() {
        // started at 08:40 on the 8th; Redis still holds the closing states of the 7th.
        // Those are the last known book, so the panel shows them instead of staying blank.
        long morning = ZonedDateTime.of(2026, 12, 8, 8, 40, 0, 0, ZONE).toInstant().toEpochMilli();
        OptionPanelEngine engine = engine(morning);
        Map<String, OptionQuote> yesterday = new LinkedHashMap<>();
        yesterday.put("ag2702", new OptionQuote(10900, 6, 10901, 1, 0, 100, 50, 0, 0,
            morning - 16 * 3_600_000L, 20261207, 0));
        yesterday.put("ag2702C11000", new OptionQuote(800, 2, 805, 3, 0, 100, 50, 0, 0,
            morning - 16 * 3_600_000L, 20261207, 0));
        engine.onBootstrap(yesterday, 2, morning);
        assertEquals(10900.0, engine.quote("ag2702").bid());
        assertEquals(1, options(chain(engine.snapshot(morning))).size());

        // the first tick of the new day replaces the closing state
        engine.onQuote("ag2702", quote(10910, 6, 10911, 1, morning + 1), false, morning + 1);
        assertEquals(10910.0, engine.quote("ag2702").bid());
        assertEquals(20261208, chain(engine.snapshot(morning + 1)).get("tradingDay"));
    }

    @Test
    void aStateOlderThanThePreviousTradingDayIsStillRefused() {
        // a record from a week ago is a leftover, not the last known book
        long morning = ZonedDateTime.of(2026, 12, 8, 8, 40, 0, 0, ZONE).toInstant().toEpochMilli();
        OptionPanelEngine engine = engine(morning);
        Map<String, OptionQuote> stale = new LinkedHashMap<>();
        stale.put("ag2702", new OptionQuote(10900, 6, 10901, 1, 0, 100, 50, 0, 0,
            morning - 7 * 86_400_000L, 20261201, 0));
        engine.onBootstrap(stale, 2, morning);
        assertNull(engine.quote("ag2702"));
        assertTrue(options(chain(engine.snapshot(morning))).isEmpty());
    }

    @Test
    void aNewTradingDayStartsAnEmptyBookAndAsksForASnapshot() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 4, T0);
        assertFalse(engine.takeRebootstrapRequest());

        long night = ZonedDateTime.of(2026, 12, 8, 21, 0, 1, 0, ZONE).toInstant().toEpochMilli();
        OptionQuote newDay = new OptionQuote(10950, 6, 10951, 1, 0, 5, 0, 0, 0, night, 20261209, 0);
        engine.onQuote("ag2702", newDay, false, night);
        assertTrue(engine.takeRebootstrapRequest());
        assertFalse(engine.takeRebootstrapRequest());
        assertEquals(20261209, chain(engine.snapshot(night)).get("tradingDay"));
        assertEquals(10950.0, engine.quote("ag2702").bid());
        // the previous day's options are gone until the snapshot or a push brings them back
        assertTrue(options(chain(engine.snapshot(night))).isEmpty());

        Map<String, OptionQuote> records = new LinkedHashMap<>();
        records.put("ag2702C11000", new OptionQuote(810, 2, 815, 3, 0, 5, 50, 0, 0, night + 10, 20261209, 0));
        records.put("ag2702P11000", quote(40, 5, 42, 5, night));          // still the old day
        engine.onBootstrap(records, 2, night + 20);
        Map<String, Object> chain = chain(engine.snapshot(night + 20));
        // the new day's option opens the book; the older-day one is kept, dated
        assertEquals(Set.of("ag2702C11000", "ag2702P11000"),
            Set.copyOf(options(chain).stream().map(row -> row.get("instrumentId")).toList()));
        assertNotNull(option(chain, "ag2702C11000").get("bidVol"));
    }

    @Test
    void theSnapshotCarriesTheFeedStateAndTheCounters() {
        OptionPanelEngine engine = engine(T0);
        engine.onBootstrap(snapshot(T0), 7, T0);
        Map<String, Object> chain = chain(engine.snapshot(T0));
        @SuppressWarnings("unchecked")
        Map<String, Object> feed = (Map<String, Object>) chain.get("feed");
        assertEquals("UP", feed.get("state"));
        assertEquals(1, feed.get("sessions"));
        assertEquals(7L, bootstrap(chain).get("millis"));
        assertEquals(T0, bootstrap(chain).get("atMs"));
        assertEquals(0.02, chain.get("rate"));
        assertTrue(((Double) chain.get("years")) > 0.13 && ((Double) chain.get("years")) < 0.14);
    }

    @Test
    void aContractCannotBelongToTwoChains() {
        Map<String, OptionPanelModel.Terms> shared = terms("ag2702", 11000);
        List<OptionPanelEngine.ChainSpec> specs = List.of(
            new OptionPanelEngine.ChainSpec("ag2702", shared, LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS, AG_TICK),
            new OptionPanelEngine.ChainSpec("au2702", shared, LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS, AG_TICK));
        assertThrows(IllegalArgumentException.class,
            () -> new OptionPanelEngine(specs, 0.02, Set.of(LocalDate.of(2026, 12, 8)), T0));
    }


    /**
     * A chain quoted around one smile: each leg spans {@code halfSpreadVol} of
     * vol on either side, so the IV spread of the frame is set directly instead
     * of falling out of a premium percentage.
     */
    private static Map<String, OptionQuote> smiledQuotes(double halfSpreadVol, long atMs) {
        Map<String, OptionQuote> records = new LinkedHashMap<>();
        double forward = 11000;
        // the same tau the engine will solve with, so the quotes really are one smile
        double years = OptionPanelEngine.productionTau(LocalDate.of(2027, 1, 25),
            LocalDate.of(2026, 12, 8));
        records.put("ag2702", quote(forward - 1, 6, forward, 1, atMs));
        for (int strike = 10600; strike <= 11400; strike += 50) {
            double k = Math.log(strike / forward);
            double vol = 0.20 + 0.6 * k * k;
            for (boolean call : new boolean[]{true, false}) {
                // a premium is monotone in vol, so pricing at vol +/- h gives a
                // quote whose implied vols are exactly that band
                double bid = OptionPricing.price(forward, strike, years, 0.02,
                    Math.max(vol - halfSpreadVol, 0.01), call);
                double ask = OptionPricing.price(forward, strike, years, 0.02,
                    vol + halfSpreadVol, call);
                String code = "ag2702" + (call ? "C" : "P") + strike;
                records.put(code, quote(bid, 5, ask, 5, atMs));
            }
        }
        return records;
    }

    private OptionPanelEngine smileEngine(long fitIntervalMs) {
        return smileEngine(fitIntervalMs, CenterStore.none());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> center(Map<String, Object> chain) {
        return (Map<String, Object>) chain.get("center");
    }

    @Test
    void theCentreSeedsOnTheGridAndSurvivesARestart(@TempDir Path directory) {
        CenterStore store = CenterStore.files(directory);
        OptionPanelEngine engine = smileEngine(0, store);
        engine.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        engine.runCenter(T0);
        Map<String, Object> chain = chain(engine.snapshot(T0));
        Map<String, Object> center = center(chain);

        // 14:00 is a grid minute of ag's session: the first converged frame seeds the centre
        assertEquals("WARMING", center.get("status"), "a day-old centre is not tradable yet");
        assertEquals("ag", center.get("product"));
        assertEquals(33300.0, center.get("halfLifeS"));
        assertEquals("2026-12-08", center.get("seedDay"));
        assertEquals(T0, center.get("atMs"));
        double[] grid = (double[]) center.get("center");
        double[] theta = (double[]) center.get("thetaC");
        assertEquals(161, grid.length);
        assertEquals(161, theta.length);
        // an empty window: the floors of ag's IV prior and z = 1.645
        assertEquals(1.645, center.get("z"));
        assertEquals(0.25 * IvPrior.bundled().sigmaIv("ag"), ((double[]) center.get("sLag"))[6], 1e-6);

        // every row in the grid carries the centre at its strike and the tradable band
        Map<String, Object> atm = options(chain).stream()
            .filter(row -> "ag2702C11000".equals(row.get("instrumentId"))).findFirst().orElseThrow();
        assertEquals(0.20, (Double) atm.get("centerVol"), 0.01, "centre near the priced smile");
        double thetaC = (Double) atm.get("thetaC");
        assertEquals(thetaC + 1.5 * 0.0008, (Double) atm.get("bandVol"), 1e-5);

        // the same minute is not a second frame; the next minute is
        engine.runCenter(T0 + 30_000);
        assertEquals(T0, center(chain(engine.snapshot(T0 + 30_000))).get("atMs"));
        engine.onQuote("ag2702", quote(10998, 6, 10999, 1, T0 + 59_000), false, T0 + 59_000);
        engine.runCenter(T0 + 60_000);
        assertEquals(T0 + 60_000, center(chain(engine.snapshot(T0 + 60_000))).get("atMs"));
        // publishing alone never runs the centre: that is the centre's own thread
        assertEquals(T0 + 60_000, center(chain(engine.snapshot(T0 + 180_000))).get("atMs"));

        // a new engine (a restart, or a chain roll) continues from the store
        engine.saveCenters();
        OptionPanelEngine restarted = smileEngine(0, store);
        restarted.onBootstrap(smiledQuotes(0.0008, T0 + 119_000), 5, T0 + 119_000);
        restarted.runCenter(T0 + 120_000);
        Map<String, Object> resumed = center(chain(restarted.snapshot(T0 + 120_000)));
        assertEquals("2026-12-08", resumed.get("seedDay"), "the restored centre keeps its seed");
        assertEquals(T0 + 120_000, resumed.get("atMs"));
    }

    @Test
    void theCentreValuesEachQuoteAgainstTheForwardItWasQuotedAt() {
        OptionPanelEngine engine = smileEngine(0, CenterStore.none());
        engine.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        engine.runCenter(T0);
        InstantCurve.Result first = engine.centerOutcome("ag2702").fit();
        assertTrue(first.valid());
        double before = midVolOf(engine, "ag2702C11000", T0);

        // the futures jump 2% and no option ticks: the table revalues every row,
        // the centre keeps each quote at the forward it was made against
        engine.onQuote("ag2702", quote(11219, 6, 11220, 1, T0 + 59_000), false, T0 + 59_000);
        engine.runCenter(T0 + 60_000);
        double after = midVolOf(engine, "ag2702C11000", T0 + 60_000);
        assertTrue(Math.abs(after - before) > 0.005, "the table follows the forward: " + before + " -> " + after);
        InstantCurve.Result unmoved = engine.centerOutcome("ag2702").fit();
        assertNotSame(first, unmoved, "the next minute ran a frame");
        assertArrayEquals(first.marketKs(), unmoved.marketKs(), 1e-12);
        assertArrayEquals(first.marketIvs(), unmoved.marketIvs(), 1e-12);

        // a quote that ticks after the move is valued at the new forward
        engine.onQuote("ag2702", quote(11219, 6, 11220, 1, T0 + 90_000), false, T0 + 90_000);
        double years = OptionPanelEngine.productionTau(LocalDate.of(2027, 1, 25), LocalDate.of(2026, 12, 8));
        for (boolean call : new boolean[]{true, false}) {
            double vol = 0.20;
            double bid = OptionPricing.price(11219.5, 11200, years, 0.0, vol - 0.0008, call);
            double ask = OptionPricing.price(11219.5, 11200, years, 0.0, vol + 0.0008, call);
            engine.onQuote("ag2702" + (call ? "C" : "P") + "11200", quote(bid, 5, ask, 5, T0 + 90_000),
                false, T0 + 90_000);
        }
        engine.runCenter(T0 + 120_000);
        double[] ks = engine.centerOutcome("ag2702").fit().marketKs();
        assertTrue(Arrays.stream(ks).anyMatch(k -> Math.abs(k - Math.log(11200 / 11219.5)) < 1e-9),
            "the re-quoted strike sits at ln(K/F_new): " + Arrays.toString(ks));
    }

    @Test
    void aStalledCentreMakesUpItsMinutesFromTheQuotesAsTheyAreNow() {
        OptionPanelEngine steady = smileEngine(0, CenterStore.none());
        OptionPanelEngine stalled = smileEngine(0, CenterStore.none());
        for (OptionPanelEngine engine : List.of(steady, stalled)) {
            engine.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
            engine.runCenter(T0);
        }
        // the same market, a futures tick every minute: one engine runs each
        // minute, the other is stalled for five and wakes at the end
        long end = T0 + 300_000;
        for (long at = T0 + 60_000; at <= end; at += 60_000) {
            steady.onQuote("ag2702", quote(10999, 6, 11000, 1, at - 1_000), false, at - 1_000);
            steady.runCenter(at);
        }
        stalled.onQuote("ag2702", quote(10999, 6, 11000, 1, end - 1_000), false, end - 1_000);
        stalled.runCenter(end);

        Map<String, Object> each = center(chain(steady.snapshot(end)));
        Map<String, Object> madeUp = center(chain(stalled.snapshot(end)));
        assertEquals(end, madeUp.get("atMs"));
        assertTrue(((Number) each.get("records")).intValue() >= 5, "every minute is a sample: " + each.get("records"));
        assertEquals(each.get("records"), madeUp.get("records"), "each made-up minute is its own sample");
        assertArrayEquals((double[]) each.get("center"), (double[]) madeUp.get("center"), 1e-12);
    }

    private double midVolOf(OptionPanelEngine engine, String instrumentId, long atMs) {
        return options(chain(engine.snapshot(atMs))).stream()
            .filter(row -> instrumentId.equals(row.get("instrumentId")))
            .map(row -> (Double) row.get("midVol")).findFirst().orElseThrow();
    }

    @Test
    void theProductKeyIsTheLeadingLetters() {
        assertEquals("ag", OptionPanelEngine.productOf("ag2702"));
        assertEquals("sc", OptionPanelEngine.productOf("SC2702"));
    }

    private OptionPanelEngine smileEngine(long fitIntervalMs, CenterStore store) {
        return smileEngine(fitIntervalMs, store, OptionPanelEngine.CentreMode.COMPUTE);
    }

    private OptionPanelEngine smileEngine(long fitIntervalMs, CenterStore store,
                                          OptionPanelEngine.CentreMode mode) {
        List<Double> strikes = new ArrayList<>();
        for (int strike = 10600; strike <= 11400; strike += 50) strikes.add((double) strike);
        double[] array = new double[strikes.size()];
        for (int i = 0; i < array.length; i++) array[i] = strikes.get(i);
        Map<String, OptionPanelModel.Terms> terms = terms("ag2702", array);
        OptionPanelEngine engine = new OptionPanelEngine(
            List.of(new OptionPanelEngine.ChainSpec("ag2702", terms, LocalDate.of(2027, 1, 25),
                SHFE_METAL, FEED_LOST_MS, AG_TICK)),
            0.02, Set.of(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2),
                LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9)), T0, fitIntervalMs, store, mode);
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, T0);
        return engine;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fit(Map<String, Object> chain) {
        return (Map<String, Object>) chain.get("fit");
    }

    @Test
    void aLiquidFramePublishesBothCurves() {
        OptionPanelEngine engine = smileEngine(0);
        engine.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        Map<String, Object> fit = fit(chain(engine.snapshot(T0)));

        assertEquals(true, fit.get("fitted"));
        assertEquals(true, fit.get("normal"));
        assertEquals(false, fit.get("residualOff"));
        assertTrue((Integer) fit.get("liquidPoints") >= 10);
        assertEquals(161, ((double[]) fit.get("k")).length);
        assertEquals(((double[]) fit.get("k")).length, ((double[]) fit.get("raw")).length);
        assertEquals(((double[]) fit.get("k")).length, ((double[]) fit.get("instant")).length);
        assertEquals(((double[]) fit.get("k")).length, ((double[]) fit.get("strikes")).length);
        double alpha = (Double) fit.get("alpha");
        assertTrue(alpha > 0 && alpha <= 1, "alpha should be a shrink factor, was " + alpha);

        // the published strikes follow the grid through the forward
        double[] strikes = (double[]) fit.get("strikes");
        double[] raw = (double[]) fit.get("raw");
        for (int i = 0; i < strikes.length; i++) {
            assertTrue(Double.isFinite(strikes[i]), "strike " + i);
            assertTrue(raw[i] > 0.05 && raw[i] < 1.0, "vol " + i + " = " + raw[i]);
        }
        // the skeleton should recover the smile the quotes were priced from
        int atTheMoney = 0;
        double worst = 0;
        for (int i = 0; i < strikes.length; i++) {
            if (Math.abs(Math.log(strikes[i] / 11000)) > 0.03) continue;
            atTheMoney++;
            worst = Math.max(worst, Math.abs(raw[i] - 0.20));
        }
        assertTrue(atTheMoney >= 5);
        assertTrue(worst < 0.02, "skeleton off by " + worst + " vol near the money");
    }

    @Test
    void theInstantCurveGoesOutOnEachFitAndIsRepeatedForALateSubscriber() {
        OptionPanelEngine engine = smileEngine(0);
        // quotes but no fit is possible: an empty curve says so
        engine.onBootstrap(Map.of("ag2702", quote(10999, 5, 11001, 5, T0)), 5, T0);
        for (InstantCurveFrame frame : engine.instantCurves(T0, 1)) assertEquals(0, frame.iv().length);

        engine.onBootstrap(smiledQuotes(0.0008, T0 + 1_000), 6, T0 + 1_000);
        List<InstantCurveFrame> frames = engine.instantCurves(T0 + 1_000, 2);
        assertEquals(1, frames.size());
        InstantCurveFrame frame = frames.get(0);
        assertEquals("ag2702", frame.chainId());
        assertEquals(T0 + 1_000, frame.fittedAt());
        // the very curve the panel shows
        Map<String, Object> shown = fit(chain(engine.snapshot(T0 + 1_000)));
        assertArrayEquals((double[]) shown.get("instant"), frame.iv(), 1e-12);
        assertEquals((Double) shown.get("forward"), frame.forward(), 1e-9);

        // nothing new: silent, then repeated with its original fit time
        assertEquals(0, engine.instantCurves(T0 + 2_000, 3).size());
        List<InstantCurveFrame> repeated = engine.instantCurves(T0 + 6_000, 4);
        assertEquals(1, repeated.size());
        assertEquals(T0 + 1_000, repeated.get(0).fittedAt());
        assertEquals(T0 + 6_000, repeated.get(0).publishedAt());

        // a panel that only displays centres publishes none
        OptionPanelEngine panel = smileEngine(0, CenterStore.none(), OptionPanelEngine.CentreMode.RECEIVE);
        panel.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        assertEquals(0, panel.instantCurves(T0, 1).size());
    }

    @Test
    void aWideFrameFallsBackToTheSkeletonAlone() {
        OptionPanelEngine engine = smileEngine(0);
        // every quote is 30% wide: the frame is not a market, so no residual
        engine.onBootstrap(smiledQuotes(0.02, T0), 5, T0);
        Map<String, Object> fit = fit(chain(engine.snapshot(T0)));

        assertEquals(true, fit.get("fitted"));
        assertEquals(false, fit.get("normal"));
        assertEquals(true, fit.get("residualOff"));
        assertEquals(1.0, fit.get("alpha"));
        double[] raw = (double[]) fit.get("raw");
        double[] instant = (double[]) fit.get("instant");
        for (int i = 0; i < raw.length; i++) {
            assertEquals(raw[i], instant[i], 1e-12, "gated curve must be the skeleton at " + i);
        }
    }

    @Test
    void theCurveIsNotRefittedFasterThanItsInterval() {
        OptionPanelEngine engine = smileEngine(60_000);
        engine.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        Map<String, Object> first = fit(chain(engine.snapshot(T0)));
        assertEquals(T0, first.get("atMs"));

        // new quotes arrive, but the interval has not elapsed
        engine.onQuote("ag2702", quote(10999, 6, 11000, 1, T0 + 1_000), false, T0 + 1_000);
        engine.onQuote("ag2702C11000", quote(400, 5, 402, 5, T0 + 1_000), false, T0 + 1_000);
        assertEquals(T0, fit(chain(engine.snapshot(T0 + 1_000))).get("atMs"));

        // the pending change is picked up once the interval has elapsed
        assertEquals(T0 + 60_000, fit(chain(engine.snapshot(T0 + 60_000))).get("atMs"));
        // and an unchanged chain is left alone from then on
        assertEquals(T0 + 60_000, fit(chain(engine.snapshot(T0 + 120_000))).get("atMs"));
    }


    /** A quote the CTP adapter would send: the exchange time, but no trading day. */
    private static OptionQuote unstamped(double bid, double ask, long eventMs) {
        return new OptionQuote(bid, 5, ask, 5, 0, 100, 50, 0, 0, eventMs, 0, 0);
    }

    @Test
    void aFeedWithoutATradingDayIsDatedByTheSessionClock() {
        OptionPanelEngine engine = engine(T0);
        long at = T0 + 1_000;
        // the futures first, then one strike: exactly the adapter's order
        engine.onQuote("ag2702", unstamped(10937, 10938, at), false, at);
        engine.onQuote("ag2702C11000", unstamped(800, 805, at), false, at);

        Map<String, Object> chain = chain(engine.snapshot(at + 100));
        // 2026-12-08 is the session day, not epoch day 0 and not a crash
        assertEquals(20261208, chain.get("tradingDay"));
        assertEquals(1, options(chain).size());
        assertTrue(chain.get("years") instanceof Number);
        assertTrue(((Number) chain.get("years")).doubleValue() > 0);
    }

    @Test
    void aChainWithoutAnOptionTickShowsNoCentre() {
        OptionPanelEngine engine = new OptionPanelEngine(
            List.of(new OptionPanelEngine.ChainSpec("ag2702", terms("ag2702", 10900, 11000, 11100),
                LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS, Double.NaN)),
            0.02, Set.of(LocalDate.of(2026, 12, 8)), T0);
        Map<String, Object> center = center(chain(engine.snapshot(T0)));
        assertEquals("UNSUPPORTED", center.get("status"), "no band on a guessed tick");
        assertTrue(String.valueOf(center.get("error")).contains("tick_size"), String.valueOf(center.get("error")));
    }

    @Test
    void theBookRollsWhenTheSessionClockEntersTheNight() {
        // the evening of the 8th belongs to the 9th: that is the trading day the
        // night session feeds, and a young book has to follow it
        OptionPanelEngine engine = new OptionPanelEngine(
            List.of(new OptionPanelEngine.ChainSpec("ag2702", terms("ag2702", 10900, 11000, 11100),
                LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS, AG_TICK)),
            0.02, Set.of(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 10)), T0);
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, T0);
        engine.onQuote("ag2702", unstamped(10937, 10938, T0), false, T0);
        assertEquals(20261208, chain(engine.snapshot(T0)).get("tradingDay"));

        long night = ZonedDateTime.of(2026, 12, 8, 21, 5, 0, 0, ZONE).toInstant().toEpochMilli();
        engine.onQuote("ag2702", unstamped(10940, 10941, night), false, night);
        Map<String, Object> rolled = chain(engine.snapshot(night + 100));
        assertEquals(20261209, rolled.get("tradingDay"));
        // the day's option rows are gone with the old book; the futures tick that
        // opened the new one is all that is there
        assertEquals(0, options(rolled).size());
        assertTrue(((Number) rolled.get("years")).doubleValue() > 0);
    }

    @Test
    void yearsAreCountedInWholeDaysLikeTheQuotingEngine() {
        assertEquals(4.0 / 365.0,
            OptionPanelEngine.productionTau(LocalDate.of(2027, 1, 25), LocalDate.of(2027, 1, 22)), 1e-12);
        assertEquals(1.0 / 365.0,
            OptionPanelEngine.productionTau(LocalDate.of(2027, 1, 25), LocalDate.of(2027, 1, 25)), 1e-12);
        assertEquals(0.0, OptionPanelEngine.productionTau(LocalDate.of(2027, 1, 25),
            LocalDate.of(2027, 1, 26)));
    }

    // ------------------------------------------------------------------ centre service (doc 33 §4)

    @Test
    void aDisplayPanelShowsTheCentreServicesFrameAsTheServiceDoes(@TempDir Path directory) {
        OptionPanelEngine service = smileEngine(0, CenterStore.files(directory));
        OptionPanelEngine panel = smileEngine(0, CenterStore.none(), OptionPanelEngine.CentreMode.RECEIVE);
        service.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        panel.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        // the display panel never computes: running it does nothing
        panel.runCenter(T0);
        assertEquals("OFFLINE", center(chain(panel.snapshot(T0))).get("status"));
        assertTrue(panel.centreFrames(T0, 1).isEmpty());

        service.runCenter(T0);
        List<CentreFrame> frames = service.centreFrames(T0, 1);
        assertEquals(1, frames.size());
        // over the wire, as the Aeron stream carries it
        UnsafeBuffer buffer = new UnsafeBuffer(ByteBuffer.allocateDirect(CentreFrameCodec.MAX_LENGTH));
        CentreFrameCodec codec = new CentreFrameCodec();
        codec.encode(frames.get(0), buffer, 0);
        panel.onCentreFrame(codec.decode(buffer, 0), T0 + 200);

        Map<String, Object> shown = chain(panel.snapshot(T0 + 1_000));
        Map<String, Object> own = chain(service.snapshot(T0 + 1_000));
        Map<String, Object> shownCentre = center(shown);
        Map<String, Object> ownCentre = center(own);
        for (String key : List.of("status", "product", "halfLifeS", "floorLag", "floorLoo", "spreadRef", "atMs",
            "tradingDay", "seedDay", "records", "forward", "tau", "z")) {
            assertEquals(ownCentre.get(key), shownCentre.get(key), key);
        }
        assertArrayEquals((double[]) ownCentre.get("center"), (double[]) shownCentre.get("center"));
        assertArrayEquals((double[]) ownCentre.get("thetaC"), (double[]) shownCentre.get("thetaC"));
        assertEquals(option(own, "ag2702C11000").get("bandVol"), option(shown, "ag2702C11000").get("bandVol"));
        assertEquals(false, shownCentre.get("stale"));

        // the service went quiet: after three minutes the panel says so, and keeps the last centre
        Map<String, Object> late = center(chain(panel.snapshot(T0 + 200 + 180_001)));
        assertEquals(true, late.get("stale"));
        assertEquals(ownCentre.get("atMs"), late.get("atMs"));
    }

    @Test
    void aFrameOfAnotherAlgorithmIsNotShown() {
        OptionPanelEngine panel = smileEngine(0, CenterStore.none(), OptionPanelEngine.CentreMode.RECEIVE);
        panel.onCentreFrame(new CentreFrame("ag2702", "ag", "scheme-e", CentreFrame.Status.SEEDING, 1, T0, null,
            0, 1, 1, 1, 1, AG_TICK, ""), T0);
        Map<String, Object> centre = center(chain(panel.snapshot(T0)));
        assertEquals("UNSUPPORTED", centre.get("status"));
        assertTrue(String.valueOf(centre.get("error")).contains("scheme-e"), centre.toString());
    }

    // ------------------------------------------------------------------ manual adjustment (doc 33 §5)

    private static CentreAdjustment adjustment(long revision, Map<Double, Double> offsets, LocalDate lastDay) {
        return new CentreAdjustment("ag2702", revision, new TreeMap<>(offsets),
            lastDay == null ? CentreAdjustment.Kind.PERIOD : CentreAdjustment.Kind.DAY_CLOSE, lastDay);
    }

    @Test
    void anAdjustmentIsExactAtItsStrikeAndLeavesTheFittedCentreAlone(@TempDir Path directory) {
        OptionPanelEngine service = smileEngine(0, CenterStore.files(directory));
        service.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        service.runCenter(T0);
        CentreFrame before = service.centreFrames(T0, 1).get(0);
        assertEquals(0, before.adjustRevision());
        assertTrue(before.view().adjust().isEmpty());

        assertTrue(service.setAdjustment(adjustment(3, Map.of(11000.0, 0.01), null)));
        assertFalse(service.setAdjustment(adjustment(2, Map.of(11000.0, 0.02), null)), "an older version is ignored");
        CentreFrame after = service.centreFrames(T0, 2).get(0);
        assertEquals(3, after.adjustRevision());
        assertArrayEquals(before.view().center(), after.view().center(), 0, "the grid carries the fitted centre");
        // the strikes 50 apart are closer than two grid steps: the offset is still exact at its strike
        SurfaceCenter.View view = after.view();
        double k = Math.log(11000.0 / view.forward());
        assertEquals(CenterBand.centerAt(view.center(), k) + 0.01, view.centerAt(k, 11000), 1e-12);
        assertEquals(CenterBand.centerAt(view.center(), Math.log(10950.0 / view.forward())),
            view.centerAt(Math.log(10950.0 / view.forward()), 10950), 1e-12, "gone by the next strike");
        assertEquals(3, view.adjust().strikes().length, "only the offset and its neighbours travel");

        // what the panel shows: the option's centre at its strike, and the curve through the knot
        Map<String, Object> chain = chain(service.snapshot(T0));
        assertEquals(Math.round(view.centerAt(k, 11000) * 1e6) / 1e6, (double) option(chain, "ag2702C11000").get("centerVol"),
            1e-6);
        Map<String, Object> shown = center(chain);
        assertEquals(3L, shown.get("adjustRevision"));
        double[] strikes = (double[]) shown.get("strikes");
        double[] centre = (double[]) shown.get("center");
        double[] raw = (double[]) shown.get("centerRaw");
        int at = -1;
        for (int i = 0; i < strikes.length; i++) if (Math.abs(strikes[i] - 11000) < 1e-3) at = i;
        assertTrue(at >= 0, "the curve passes through the adjusted strike");
        assertEquals(0.01, centre[at] - raw[at], 2e-6);

        // the next minute fits from the fitted centre, not from the shifted one
        OptionPanelEngine plain = smileEngine(0, CenterStore.files(directory.resolve("plain")));
        plain.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        plain.runCenter(T0);
        service.runCenter(T0 + 60_000);
        plain.runCenter(T0 + 60_000);
        assertArrayEquals(plain.centreFrames(T0 + 60_000, 1).get(0).view().center(),
            service.centreFrames(T0 + 60_000, 3).get(0).view().center(), 0);

        assertTrue(service.setAdjustment(adjustment(4, Map.of(), null)), "a reset is a version too");
        CentreFrame reset = service.centreFrames(T0 + 60_000, 5).get(0);
        assertEquals(4, reset.adjustRevision());
        assertTrue(reset.view().adjust().isEmpty());
        assertFalse(center(chain(service.snapshot(T0 + 60_000))).containsKey("centerRaw"));
    }

    @Test
    void aDayCloseAdjustmentEndsWithItsTradingDayAndIsReportedOnce(@TempDir Path directory) {
        OptionPanelEngine service = smileEngine(0, CenterStore.files(directory));
        service.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        service.runCenter(T0);
        LocalDate day = service.centreFrames(T0, 1).get(0).view().tradingDay();
        service.setAdjustment(adjustment(1, Map.of(11000.0, 0.01), day));
        assertEquals(1, service.centreFrames(T0, 2).get(0).adjustRevision());
        assertTrue(service.newlyExpiredAdjustments().isEmpty());

        service.setAdjustment(adjustment(2, Map.of(11000.0, 0.01), day.minusDays(1)));
        CentreFrame expired = service.centreFrames(T0, 3).get(0);
        assertEquals(0, expired.adjustRevision());
        assertTrue(expired.view().adjust().isEmpty());
        assertEquals(Map.of("ag2702", 2L), service.newlyExpiredAdjustments());
        assertTrue(service.newlyExpiredAdjustments().isEmpty(), "each expiry once");
    }

    @Test
    void theDisplayPanelReadsTheAdjustmentOffTheWire(@TempDir Path directory) {
        OptionPanelEngine service = smileEngine(0, CenterStore.files(directory));
        OptionPanelEngine panel = smileEngine(0, CenterStore.none(), OptionPanelEngine.CentreMode.RECEIVE);
        service.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        panel.onBootstrap(smiledQuotes(0.0008, T0), 5, T0);
        service.runCenter(T0);
        service.setAdjustment(adjustment(6, Map.of(11000.0, -0.008), null));
        UnsafeBuffer buffer = new UnsafeBuffer(ByteBuffer.allocateDirect(CentreFrameCodec.MAX_LENGTH));
        CentreFrameCodec codec = new CentreFrameCodec();
        codec.encode(service.centreFrames(T0, 1).get(0), buffer, 0);
        panel.onCentreFrame(codec.decode(buffer, 0), T0 + 100);
        Map<String, Object> shown = chain(panel.snapshot(T0 + 200));
        Map<String, Object> own = chain(service.snapshot(T0 + 200));
        assertEquals(option(own, "ag2702C11000").get("centerVol"), option(shown, "ag2702C11000").get("centerVol"));
        assertEquals(option(own, "ag2702C11000").get("bandVol"), option(shown, "ag2702C11000").get("bandVol"));
        assertArrayEquals((double[]) center(own).get("centerRaw"), (double[]) center(shown).get("centerRaw"));
        assertEquals(6L, center(shown).get("adjustRevision"));
    }

    @Test
    void aDisplayPanelTakesNoAdjustment() {
        OptionPanelEngine panel = smileEngine(0, CenterStore.none(), OptionPanelEngine.CentreMode.RECEIVE);
        assertFalse(panel.setAdjustment(adjustment(1, Map.of(11000.0, 0.01), null)));
    }
}
