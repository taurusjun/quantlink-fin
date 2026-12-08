package com.quantlink.fin.runner.panel;

import com.quantlink.fin.runtime.panel.TradingSessions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    private static LocalDate januaryOnly(int deliveryMonth) throws IOException {
        if (deliveryMonth != 2702) throw new IOException("no calendar for " + deliveryMonth);
        return com.quantlink.fin.runtime.panel.OptionExpiry.shfe(
            java.time.YearMonth.of(2027, 2), JANUARY_2027);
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
            "ag2702C11000", call("800.0000", "805.0000")), today, month -> {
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
            "ag2703C11000", call("900.0000", "905.0000")), TODAY, month -> {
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
            "au2702C500", call("10.0000", "12.0000")), TODAY, month -> LocalDate.of(2027, 1, 25));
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
        List<OptionPanelMain.ChainSpec> first = OptionPanelMain.chainSpecs(snapshot, before, month ->
            month == 2701 ? LocalDate.of(2026, 12, 25) : LocalDate.of(2027, 1, 25));
        List<OptionPanelMain.ChainSpec> second = OptionPanelMain.chainSpecs(snapshot, after, month ->
            month == 2701 ? LocalDate.of(2026, 12, 25) : LocalDate.of(2027, 1, 25));
        assertEquals("ag2701", first.get(0).spec().underlyingId());
        assertEquals("ag2702", second.get(0).spec().underlyingId());
        assertEquals(LocalDate.of(2027, 1, 25), second.get(0).expiry());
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
            snapshot, TODAY, month -> month == 2701 ? LocalDate.of(2026, 12, 25)
                : LocalDate.of(2027, 1, 25));
        assertEquals("ag2701", nearest.get(0).spec().underlyingId());
        // an explicit request is honoured even though ag2701 is nearer
        List<OptionPanelMain.ChainSpec> asked = OptionPanelMain.chainSpecs(
            snapshot, TODAY, month -> month == 2701 ? LocalDate.of(2026, 12, 25)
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
            snapshot, TODAY, month -> month == 2701 ? LocalDate.of(2026, 12, 25)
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
            snapshot, TODAY, month -> LocalDate.of(2027, 1, 25), List.of("ag2702"));
        assertTrue(asked.isEmpty());
    }

    @Test
    void theExpiryIsTheFifthToLastTradingDayOfTheMonthBefore() throws Exception {
        StubControlPlane controlPlane = new StubControlPlane();
        OptionPanelMain process = new OptionPanelMain(settings(), controlPlane);
        assertEquals(LocalDate.of(2027, 1, 25), process.expiryDate(2702));
        assertTrue(controlPlane.calendarRequests.contains("2027-1"));
    }

    @Test
    void theSettingsDefaultToTheConfiguredProductsAndAnHourlyRate() {
        OptionPanelMain.Settings settings = OptionPanelMain.Settings.fromEnvironment();
        assertEquals(List.of("ag", "au", "al"), settings.products());
        assertTrue(settings.publishIntervalMs() > 0);
        assertTrue(settings.rate() > 0);
        assertEquals(5_000, settings.feedLossMs());
    }

    private static OptionPanelMain.Settings settings() {
        return new OptionPanelMain.Settings("127.0.0.1", 1, 1_000, "", "", "",
            List.of("ag"), List.of(), 0.02, 5_000, 1_000);
    }

    /** Answers the calendar with January 2027 and the session phases with a day session. */
    private static final class StubControlPlane implements OptionPanelMain.ControlPlane {
        final List<String> calendarRequests = new java.util.concurrent.CopyOnWriteArrayList<>();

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
        public boolean publish(String json) {
            return true;
        }
    }
}
