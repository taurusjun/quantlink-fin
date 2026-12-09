package com.quantlink.fin.runner.panel;

import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.TradingSessions;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionPanelEngineTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** A Tuesday afternoon, inside continuous trading. */
    private static final long T0 = ZonedDateTime.of(2026, 12, 8, 14, 0, 0, 0, ZONE).toInstant().toEpochMilli();
    private static final long FEED_LOST_MS = 5_000;
    private static final int TRADING_DAY = 20261208;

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
                LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS)),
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
            new OptionPanelEngine.ChainSpec("ag2702", shared, LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS),
            new OptionPanelEngine.ChainSpec("au2702", shared, LocalDate.of(2027, 1, 25), SHFE_METAL, FEED_LOST_MS));
        assertThrows(IllegalArgumentException.class,
            () -> new OptionPanelEngine(specs, 0.02, Set.of(LocalDate.of(2026, 12, 8)), T0));
    }

    @Test
    void yearsRunToThreeInTheAfternoonOfTheExpiryDate() {
        long expiryEve = ZonedDateTime.of(2027, 1, 22, 15, 0, 0, 0, ZONE).toInstant().toEpochMilli();
        assertEquals(3.0 / 365.0, OptionPanelEngine.yearsUntil(LocalDate.of(2027, 1, 25), expiryEve), 1e-12);
        long expiryClose = ZonedDateTime.of(2027, 1, 25, 15, 0, 0, 0, ZONE).toInstant().toEpochMilli();
        assertEquals(0.0, OptionPanelEngine.yearsUntil(LocalDate.of(2027, 1, 25), expiryClose));
    }
}
