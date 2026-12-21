package com.quantlink.fin.runner.panel;

import com.quantlink.fin.runtime.panel.OptionExpiry;
import com.quantlink.fin.runtime.panel.TradingSessions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.WebSocket;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which chains the panel process picks out of the first-screen snapshot. */
class OptionPanelMainTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final Set<LocalDate> JANUARY_2027 = Set.of(
        LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 6),
        LocalDate.of(2027, 1, 7), LocalDate.of(2027, 1, 8),
        LocalDate.of(2027, 1, 11), LocalDate.of(2027, 1, 12), LocalDate.of(2027, 1, 13),
        LocalDate.of(2027, 1, 14), LocalDate.of(2027, 1, 15),
        LocalDate.of(2027, 1, 18), LocalDate.of(2027, 1, 19), LocalDate.of(2027, 1, 20),
        LocalDate.of(2027, 1, 21), LocalDate.of(2027, 1, 22),
        LocalDate.of(2027, 1, 25), LocalDate.of(2027, 1, 26), LocalDate.of(2027, 1, 27),
        LocalDate.of(2027, 1, 28), LocalDate.of(2027, 1, 29));

    /** A record as the quote cache stores it, with the fields the parser reads. */
    private static String record(String tradingDay, String bid, String ask, int bidQty, int askQty) {
        return "{\"ActionDay\":\"" + tradingDay + "\",\"TradingDay\":\"" + tradingDay + "\","
            + "\"BidPrice1\":\"" + bid + "\",\"BidVolume1\":" + bidQty + ","
            + "\"AskPrice1\":\"" + ask + "\",\"AskVolume1\":" + askQty + ","
            + "\"LastPrice\":\"" + bid + "\",\"Volume\":100,\"OpenInterest\":\"50.0000\","
            + "\"UpperLimitPrice\":\"20000.0000\",\"LowerLimitPrice\":\"0.5000\","
            + "\"UpdateTime\":\"14:00:00\",\"UpdateMillisec\":0}";
    }

    /** Dates an expiry from the January calendar; every other month is unknown. */
    private static LocalDate januaryOnly(String product, int deliveryMonth) throws IOException {
        if (deliveryMonth != 2702) throw new IOException("no calendar for " + deliveryMonth);
        return OptionExpiry.shfe(
            YearMonth.of(2027, 2), JANUARY_2027);
    }

    private static Map<String, String> snapshot(String... pairs) {
        Map<String, String> records = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) records.put(pairs[i], pairs[i + 1]);
        return records;
    }

    private static String future() {
        return record("20261208", "10909.0000", "10913.0000", 6, 1);
    }

    private static String call(String bid, String ask) {
        return record("20261208", bid, ask, 2, 3);
    }

    @Test
    void theOptionTickComesFromTheInstrumentsTableTickSize() {
        Map<String, Double> ticks = OptionPanelMain.optionTicks(List.of(
            instrument("au2702C600", 0.02),
            instrument("au2702P600", 0.02),
            // the futures row has its own, coarser tick: it is not the options'
            instrument("au2702", 0.05),
            instrument("i2511-C-620", 0.1),
            instrument("SR701C5000", 0.5),
            // a row without a tick is not counted, so the month has none
            instrument("ag2702C11000", null)));
        assertEquals(0.02, ticks.get("au2702"));
        assertEquals(0.1, ticks.get("i2511"));
        assertEquals(0.5, ticks.get("sr701"), "keyed on the lower-cased underlying");
        assertFalse(ticks.containsKey("ag2702"));
    }

    private static Map<String, Object> instrument(String id, Double tickSize) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        if (tickSize != null) row.put("tick_size", tickSize);
        return row;
    }

    @Test
    void aChainIsItsFuturesAndItsOptionsOfTheSameMonth() throws Exception {
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(snapshot(
            "ag2702", future(),
            "ag2702C11000", call("800.0000", "805.0000"),
            "ag2702P11000", call("40.0000", "42.0000")), TODAY, OptionPanelMainTest::januaryOnly);
        assertEquals(1, chains.size());
        assertEquals("ag2702", chains.get(0).spec().underlyingId());
        assertEquals(Set.of("ag2702C11000", "ag2702P11000"), chains.get(0).spec().terms().keySet());
        assertEquals(LocalDate.of(2027, 1, 25), chains.get(0).expiry());
        assertEquals(LocalDate.of(2027, 1, 25), chains.get(0).spec().expiryDate());
        assertTrue(chains.get(0).spec().terms().get("ag2702C11000").call());
        assertEquals(11000, chains.get(0).spec().terms().get("ag2702C11000").strike());
    }

    @Test
    void theOwnerOfAnOptionIsNotPartOfTheChain() throws Exception {
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(snapshot(
            "ag2702", future(),
            "ag2702C11000", call("800.0000", "805.0000"),
            "au2702C500", call("10.0000", "12.0000"),
            "ag2703C11000", call("900.0000", "905.0000")), TODAY, OptionPanelMainTest::januaryOnly);
        assertEquals(Set.of("ag2702C11000"), chains.get(0).spec().terms().keySet());
    }

    @Test
    void aContractWithoutAQuoteIsNotPartOfTheChain() throws Exception {
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(snapshot(
            "ag2702", future(),
            "ag2702C11000", call("800.0000", "805.0000"),
            // no trading day: not a state of any day
            "ag2702P11000", "{\"ActionDay\":\"20261208\"}",
            // a key that is not a contract of the chain at all
            "ag2702C11000X", call("1.0000", "2.0000")), TODAY, OptionPanelMainTest::januaryOnly);
        assertEquals(Set.of("ag2702C11000"), chains.get(0).spec().terms().keySet());
    }

    @Test
    void monthsWithoutFuturesOrWithoutOptionsAreNotChains() throws Exception {
        // futures without options, and options without futures
        assertTrue(OptionPanelMain.chainSpecs(snapshot(
            "ag2702", future()), TODAY, OptionPanelMainTest::januaryOnly).isEmpty());
        assertTrue(OptionPanelMain.chainSpecs(snapshot(
            "ag2702C11000", call("800.0000", "805.0000")), TODAY,
            OptionPanelMainTest::januaryOnly).isEmpty());
    }

    @Test
    void anExpiredMonthIsSkippedForTheNextLiveOne() throws Exception {
        // ag2701's options expired in December 2026; ag2702's in January 2027
        LocalDate today = LocalDate.of(2026, 12, 30);
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(snapshot(
            "ag2701", future(),
            "ag2701C11000", call("800.0000", "805.0000"),
            "ag2702", future(),
            "ag2702C11000", call("800.0000", "805.0000")), today, (product, month) -> {
                // ag2701 expires 2026-12-25, ag2702 on 2027-01-25
                return month == 2701 ? LocalDate.of(2026, 12, 25) : LocalDate.of(2027, 1, 25);
            });
        assertEquals(1, chains.size());
        assertEquals("ag2702", chains.get(0).spec().underlyingId());
    }

    @Test
    void onlyTheNearestLiveMonthOfAProductIsShown() throws Exception {        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(snapshot(
            "ag2702", future(),
            "ag2702C11000", call("800.0000", "805.0000"),
            "ag2703", future(),
            "ag2703C11000", call("900.0000", "905.0000")), TODAY, (product, month) -> {
                if (month == 2702) return LocalDate.of(2027, 1, 25);
                return LocalDate.of(2027, 2, 22);
            });
        assertEquals(1, chains.size());
        assertEquals("ag2702", chains.get(0).spec().underlyingId());
    }

    @Test
    void productsAreKeptApart() throws Exception {
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(snapshot(
            "ag2702", future(),
            "ag2702C11000", call("800.0000", "805.0000"),
            "au2702", record("20261208", "500.00", "500.10", 3, 2),
            "au2702C500", call("10.0000", "12.0000")), TODAY, (product, month) -> LocalDate.of(2027, 1, 25));
        assertEquals(List.of("ag2702", "au2702"),
            chains.stream().map(chain -> chain.spec().underlyingId()).toList());
        assertEquals(Set.of("ag2702C11000"), chains.get(0).spec().terms().keySet());
        assertEquals(Set.of("au2702C500"), chains.get(1).spec().terms().keySet());
    }

    @Test
    void aChainRollsToTheNextMonthOnceTheFrontOneExpires() throws Exception {
        Map<String, String> snapshot = snapshot(
            "ag2701", future(),
            "ag2701C11000", call("800.0000", "805.0000"),
            "ag2702", future(),
            "ag2702C11000", call("820.0000", "825.0000"));
        // two days across the expiry of ag2701's options, which is on the 25th of December
        LocalDate before = LocalDate.of(2026, 12, 24);
        LocalDate after = LocalDate.of(2026, 12, 28);
        List<OptionPanelMain.ChainSpec> first = OptionPanelMain.chainSpecs(snapshot, before, (product, month) ->
            month == 2701 ? LocalDate.of(2026, 12, 25) : LocalDate.of(2027, 1, 25));
        List<OptionPanelMain.ChainSpec> second = OptionPanelMain.chainSpecs(snapshot, after, (product, month) ->
            month == 2701 ? LocalDate.of(2026, 12, 25) : LocalDate.of(2027, 1, 25));
        assertEquals("ag2701", first.get(0).spec().underlyingId());
        assertEquals("ag2702", second.get(0).spec().underlyingId());
        assertEquals(LocalDate.of(2027, 1, 25), second.get(0).expiry());
    }

    @Test
    void aProductPrefixDoesNotPullInOtherProducts() throws Exception {
        // 'p' must not take pb, pg or pp; the pattern is only a coarse filter
        Map<String, String> snapshot = snapshot(
            "p2701", record("20261208", "8000.0000", "8001.0000", 6, 1),
            "p2701C8000", call("100.0000", "105.0000"),
            "pb2701", record("20261208", "17000.0000", "17001.0000", 6, 1),
            "pb2701C17000", call("200.0000", "205.0000"),
            "pg2701", record("20261208", "5000.0000", "5001.0000", 6, 1),
            "pg2701C5000", call("300.0000", "305.0000"));
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> LocalDate.of(2027, 1, 25));
        // two chains on their own product, and p takes only its own options
        for (OptionPanelMain.ChainSpec chain : chains) {
            String underlying = chain.spec().underlyingId();
            Set<String> terms = chain.spec().terms().keySet();
            assertTrue(terms.stream().allMatch(t -> t.startsWith(underlying)),
                underlying + " took another product's options: " + terms);
        }
    }

    @Test
    void aDashedOptionKeyIsReadAndKept() throws Exception {
        // DCE and GFEX spell options with dashes: i2511-C-620, lc2605-P-186000
        Map<String, String> snapshot = snapshot(
            "i2511", record("20261208", "800.0000", "801.0000", 6, 1),
            "i2511-C-620", call("30.0000", "35.0000"),
            "i2511-P-620", call("20.0000", "25.0000"),
            "i2511-C-630", call("25.0000", "30.0000"));
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> LocalDate.of(2026, 12, 25));
        assertEquals(1, chains.size());
        assertEquals("i2511", chains.get(0).spec().underlyingId());
        assertEquals(Set.of("i2511-C-620", "i2511-P-620", "i2511-C-630"),
            chains.get(0).spec().terms().keySet());
        // the dashed key keeps its exact spelling as the instrument id
        assertEquals(620, chains.get(0).spec().terms().get("i2511-C-620").strike());
        assertTrue(chains.get(0).spec().terms().get("i2511-C-620").call());
        assertFalse(chains.get(0).spec().terms().get("i2511-P-620").call());
    }

    @Test
    void aSpreadKeyIsNotAnOption() throws Exception {
        // 'SPD SR511&SR607' is a spread combination, not a tradable option
        Map<String, String> snapshot = snapshot(
            "i2511", record("20261208", "800.0000", "801.0000", 6, 1),
            "i2511-C-620", call("30.0000", "35.0000"),
            "SPD SR511&SR607", record("20261208", "10.0000", "11.0000", 1, 1));
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> LocalDate.of(2026, 12, 25));
        assertEquals(1, chains.size());
        assertEquals(Set.of("i2511-C-620"), chains.get(0).spec().terms().keySet());
    }

    @Test
    void theThreeSpellingsAllParseToTheSameMonth() {
        assertEquals(2702, OptionPanelMain.monthOf("2702"));
        assertEquals(2701, OptionPanelMain.monthOf("701"));
        assertEquals(2511, OptionPanelMain.monthOf("2511"));
        assertEquals(2605, OptionPanelMain.monthOf("605"));
    }

    @Test
    void theQuoteSourceIsChosenByConfiguration() {
        // a host with its own CTP adapter needs neither a cache nor the remote feed
        OptionPanelMain.Settings aeron = new OptionPanelMain.Settings("", 0, 0,
            "", "", "", "/var/lib/quantlink-fin/aeron", "aeron:ipc", 1001, "SIMVENUE", "",
            List.of("ag"), List.of(), 0.02, 5_000, 1_000, 3_000, "build/panel-center-test", "",
            OptionPanelMain.Role.CENTRE, "", "centre-test");
        assertTrue(aeron.hasAeron());
        assertFalse(aeron.hasRedis());
        assertFalse(aeron.hasFeed());

        // every other host reads the cache and follows the quote center
        OptionPanelMain.Settings quoteCenter = settings();
        assertFalse(quoteCenter.hasAeron());
        assertTrue(quoteCenter.hasRedis());
    }

    @Test
    void aZhengzhouProductKeepsItsUpperCaseKeys() throws Exception {
        // CZCE quotes upper case; the product is configured lower case
        Map<String, String> snapshot = snapshot(
            "MA701", record("20261208", "2400.0000", "2401.0000", 6, 1),
            "MA701C2400", call("50.0000", "55.0000"),
            "MA701P2400", call("40.0000", "45.0000"));
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> LocalDate.of(2027, 1, 25), List.of("ma2701"));
        assertEquals(1, chains.size());
        // the chain and its contracts keep the exchange spelling
        assertEquals("MA701", chains.get(0).spec().underlyingId());
        assertEquals(Set.of("MA701C2400", "MA701P2400"), chains.get(0).spec().terms().keySet());
    }

    @Test
    void twoProductsThatDifferOnlyInCaseAreSeparateChains() throws Exception {
        // 'p' (DCE palm oil, lower case) and a hypothetical 'P' must not merge
        Map<String, String> snapshot = snapshot(
            "p2701", record("20261208", "8000.0000", "8001.0000", 6, 1),
            "p2701C8000", call("100.0000", "105.0000"),
            "P2701", record("20261208", "9000.0000", "9001.0000", 6, 1),
            "P2701C9000", call("200.0000", "205.0000"));
        List<OptionPanelMain.ChainSpec> chains = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> LocalDate.of(2027, 1, 25));
        // each chain keeps exactly its own options, never the other spelling's
        assertFalse(chains.isEmpty());
        for (OptionPanelMain.ChainSpec chain : chains) {
            String underlying = chain.spec().underlyingId();
            Set<String> expected = underlying.equals("p2701")
                ? Set.of("p2701C8000") : Set.of("P2701C9000");
            assertEquals(expected, chain.spec().terms().keySet(),
                underlying + " must not take the other spelling's options");
        }
    }

    @Test
    void aRequestedMonthIsShownInsteadOfTheNearestOne() throws Exception {
        Map<String, String> snapshot = snapshot(
            "ag2701", future(),
            "ag2701C11000", call("800.0000", "805.0000"),
            "ag2702", record("20261208", "10920.0000", "10924.0000", 6, 1),
            "ag2702C11000", call("820.0000", "825.0000"));
        // without a request the nearest live month wins, which is ag2701
        List<OptionPanelMain.ChainSpec> nearest = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> month == 2701 ? LocalDate.of(2026, 12, 25)
                : LocalDate.of(2027, 1, 25));
        assertEquals("ag2701", nearest.get(0).spec().underlyingId());
        // an explicit request is honoured even though ag2701 is nearer
        List<OptionPanelMain.ChainSpec> asked = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> month == 2701 ? LocalDate.of(2026, 12, 25)
                : LocalDate.of(2027, 1, 25), List.of("ag2702"));
        assertEquals(1, asked.size());
        assertEquals("ag2702", asked.get(0).spec().underlyingId());
        assertEquals(Set.of("ag2702C11000"), asked.get(0).spec().terms().keySet());
    }

    @Test
    void severalRequestedMonthsAreAllShown() throws Exception {
        Map<String, String> snapshot = snapshot(
            "ag2701", future(),
            "ag2701C11000", call("800.0000", "805.0000"),
            "ag2702", record("20261208", "10920.0000", "10924.0000", 6, 1),
            "ag2702C11000", call("820.0000", "825.0000"));
        List<OptionPanelMain.ChainSpec> asked = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> month == 2701 ? LocalDate.of(2026, 12, 25)
                : LocalDate.of(2027, 1, 25), List.of("ag2701", "ag2702"));
        assertEquals(2, asked.size());
        assertEquals(List.of("ag2701", "ag2702"),
            asked.stream().map(chain -> chain.spec().underlyingId()).toList());
    }

    @Test
    void aRequestedMonthWithoutOptionsIsNotAChain() throws Exception {
        Map<String, String> snapshot = snapshot(
            "ag2701", future(),
            "ag2701C11000", call("800.0000", "805.0000"),
            "ag2702", record("20261208", "10920.0000", "10924.0000", 6, 1));
        List<OptionPanelMain.ChainSpec> asked = OptionPanelMain.chainSpecs(
            snapshot, TODAY, (product, month) -> LocalDate.of(2027, 1, 25), List.of("ag2702"));
        assertTrue(asked.isEmpty());
    }

    @Test
    void theExpiryIsTheFifthToLastTradingDayOfTheMonthBefore() throws Exception {
        StubControlPlane controlPlane = new StubControlPlane();
        OptionPanelMain process = new OptionPanelMain(settings(), controlPlane);
        assertEquals(LocalDate.of(2027, 1, 25), process.expiryDate("ag", 2702));
        assertTrue(controlPlane.calendarRequests.contains("2027-1"));
    }

    @Test
    void theSettingsDefaultToTheConfiguredProductsAndAZeroRate() {
        OptionPanelMain.Settings settings = OptionPanelMain.Settings.from(Map.of(), OptionPanelMain.Role.PANEL);
        assertEquals(OptionPanelMain.Role.PANEL, settings.role());
        assertEquals(List.of("ag", "au", "al"), settings.products());
        assertTrue(settings.publishIntervalMs() > 0);
        // futures options are valued on the forward, so the default carries no
        // rate: the quoting engine does the same and the two vols must agree
        assertEquals(0.0, settings.rate());
        assertEquals(5_000, settings.feedLossMs());
        assertTrue(settings.fitIntervalMs() >= 1_000);
    }

    private static OptionPanelMain.Settings settings() {
        return new OptionPanelMain.Settings("127.0.0.1", 1, 1_000, "", "", "",
            "", "aeron:ipc", 1001, "", "",
            List.of("ag"), List.of(), 0.02, 5_000, 1_000, 3_000, "build/panel-center-test", "",
            OptionPanelMain.Role.CENTRE, "", "centre-test");
    }

    /** Answers the calendar with January 2027 and the session phases with a day session. */
    private static final class StubControlPlane implements OptionPanelMain.ControlPlane {
        final List<String> calendarRequests = new CopyOnWriteArrayList<>();

        @Override
        public Set<LocalDate> tradingDays(int year, int month) throws IOException {
            calendarRequests.add(year + "-" + month);
            if (year == 2027 && month == 1) return JANUARY_2027;
            throw new IOException("no calendar for " + year + "-" + month);
        }

        @Override
        public List<TradingSessions.Phase> phases(String instrumentId) {
            return List.of(new TradingSessions.Phase("DAY_PM", LocalTime.of(13, 30), LocalTime.of(15, 0), true));
        }

        @Override
        public List<Map<String, Object>> instruments() {
            return List.of();
        }

        @Override
        public boolean publish(String json) {
            return true;
        }

        @Override
        public String centerState(String chainId) {
            return null;
        }

        @Override
        public boolean backupCenterState(String chainId, String json) {
            return true;
        }

        @Override
        public CompletableFuture<WebSocket> dialCentreRuntime(WebSocket.Listener listener) {
            return CompletableFuture.failedFuture(new IOException("no control plane in this test"));
        }

        @Override
        public int sendCentreReceipt(String json) {
            return 200;
        }
    }
}
