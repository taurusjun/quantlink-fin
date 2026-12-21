package com.quantlink.fin.runner.panel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.TradingSessions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

/**
 * The warm-up builds a READY centre from history and the live panel takes it
 * over: five trading days of quotes in, a centre file out, and a panel engine
 * started on the next day restores it instead of seeding a new one.
 */
class CenterWarmupMainTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<LocalDate> DAYS = List.of(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8),
        LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11));
    private static final LocalDate EXPIRY = LocalDate.of(2027, 1, 25);
    private static final List<TradingSessions.Phase> PHASES = List.of(
        new TradingSessions.Phase("DAY_AM1", LocalTime.of(9, 0), LocalTime.of(10, 15), true));

    /** Half an hour of the morning session on each day, one frame a minute, a stable smile. */
    private static Path export(Path directory) throws Exception {
        Path csv = directory.resolve("ag2702.csv");
        long frame = 0;
        try (BufferedWriter out = Files.newBufferedWriter(csv, StandardCharsets.UTF_8)) {
            out.write("frame,ts,tradingDay,code,cp,K,bid,ask,forward\n");
            for (LocalDate day : DAYS) {
                double years = OptionPanelEngine.productionTau(EXPIRY, day);
                int tradingDay = Integer.parseInt(day.format(DateTimeFormatter.BASIC_ISO_DATE));
                for (int minute = 1; minute <= 30; minute++) {
                    long ts = ZonedDateTime.of(day, LocalTime.of(9, minute), ZONE).toInstant().toEpochMilli();
                    double forward = 11000 + 5 * Math.sin(minute / 5.0);
                    for (int strike = 10600; strike <= 11400; strike += 50) {
                        double k = Math.log(strike / forward);
                        double vol = 0.20 + 0.6 * k * k;
                        for (boolean call : new boolean[]{true, false}) {
                            double bid = OptionPricing.price(forward, strike, years, 0.0, vol - 0.0008, call);
                            double ask = OptionPricing.price(forward, strike, years, 0.0, vol + 0.0008, call);
                            out.write(frame + "," + ts + "," + tradingDay + ",ag2702" + (call ? "C" : "P") + strike
                                + "," + (call ? "C" : "P") + "," + strike + "," + bid + "," + ask + "," + forward + "\n");
                        }
                    }
                    frame++;
                }
            }
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("chainId", "ag2702");
        meta.put("expiry", EXPIRY.toString());
        meta.put("calendar", DAYS.stream().map(day -> day.format(DateTimeFormatter.BASIC_ISO_DATE)).toList());
        meta.put("phases", List.of(Map.of("type", "DAY_AM1", "start", "09:00", "end", "10:15", "tradable", true)));
        meta.put("optionTick", 0.5);
        new ObjectMapper().writeValue(directory.resolve("ag2702.csv.meta.json").toFile(), meta);
        return csv;
    }

    @Test
    void fiveDaysOfHistoryHandTheLivePanelAReadyCentre(@TempDir Path directory) throws Exception {
        Path centres = directory.resolve("centres");
        CenterWarmupMain.Summary summary = CenterWarmupMain.warmUp(export(directory), centres);
        assertEquals("READY", summary.status(), "seeded on the first day, four trading days later it is tradable");
        assertEquals("2026-12-07", summary.seedDay());
        assertTrue(Files.isRegularFile(centres.resolve("center-ag2702.json")));

        // the panel goes live on the next trading day and restores the warmed-up centre
        LocalDate live = LocalDate.of(2026, 12, 14);
        long open = ZonedDateTime.of(live, LocalTime.of(9, 1), ZONE).toInstant().toEpochMilli();
        Set<LocalDate> calendar = new TreeSet<>(DAYS);
        calendar.add(live);
        OptionPanelEngine engine = new OptionPanelEngine(
            List.of(new OptionPanelEngine.ChainSpec("ag2702", ReplayExport.read(directory.resolve("ag2702.csv")).terms(),
                EXPIRY, PHASES, 5_000, 0.5)),
            0.0, calendar, open, 60_000, CenterStore.files(centres));
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, open);
        engine.onBootstrap(liveQuotes(live, open), 5, open);
        engine.runCenter(open);
        @SuppressWarnings("unchecked")
        Map<String, Object> center = (Map<String, Object>) engine.snapshot(open).get(0).get("center");
        assertEquals("READY", center.get("status"), "tradable from the first live minute");
        assertEquals("2026-12-07", center.get("seedDay"), "the warmed-up centre, not a new seed");
        assertEquals(open, center.get("atMs"));
    }

    /** The live morning's first minute, on the same smile. */
    private static Map<String, OptionQuote> liveQuotes(LocalDate day, long atMs) {
        int tradingDay = Integer.parseInt(day.format(DateTimeFormatter.BASIC_ISO_DATE));
        double years = OptionPanelEngine.productionTau(EXPIRY, day);
        Map<String, OptionQuote> quotes = new LinkedHashMap<>();
        quotes.put("ag2702", new OptionQuote(10999.5, 5, 11000.5, 5, 0, 100, 50, 0, 0, atMs, tradingDay, 0));
        for (int strike = 10600; strike <= 11400; strike += 50) {
            double k = Math.log(strike / 11000.0);
            double vol = 0.20 + 0.6 * k * k;
            for (boolean call : new boolean[]{true, false}) {
                double bid = OptionPricing.price(11000, strike, years, 0.0, vol - 0.0008, call);
                double ask = OptionPricing.price(11000, strike, years, 0.0, vol + 0.0008, call);
                quotes.put("ag2702" + (call ? "C" : "P") + strike,
                    new OptionQuote(bid, 5, ask, 5, 0, 100, 50, 0, 0, atMs, tradingDay, 0));
            }
        }
        return quotes;
    }
}
