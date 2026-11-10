package com.quantlink.fin.replay;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class U50CsvReplayReaderTest {
    private static final Path FIXTURE = Path.of("../../tests/fixtures/u50_sample.csv");

    @Test
    void parsesFixtureAndCountsFuturesAndOptions() throws Exception {
        List<ReplayTick> ticks = new ArrayList<>();
        ReplayStats stats = new U50CsvReplayReader(FIXTURE, Set.of(), 0).replay(ticks::add);

        assertEquals(100, stats.total());
        assertEquals(99, stats.options());
        assertEquals(1, stats.futures());
        assertEquals(0, stats.malformed());
        assertEquals(100, ticks.size());

        ReplayTick first = ticks.get(0);
        assertEquals("ad2604C26200", first.instrumentId());
        assertTrue(first.option());
        assertTrue(first.bid1() > 0);
        assertTrue(first.ask1() >= 0);
        assertTrue(first.tickSize() > 0);
        assertTrue(first.timestampNanos() > 0);
    }

    @Test
    void filtersBySymbol() throws Exception {
        List<ReplayTick> ticks = new ArrayList<>();
        ReplayStats stats = new U50CsvReplayReader(FIXTURE, Set.of("ad2605"), 0).replay(ticks::add);

        assertEquals(1, stats.total());
        assertEquals(1, stats.futures());
        assertEquals(0, stats.options());
        assertEquals(99, stats.filtered());
        assertEquals("ad2605", ticks.get(0).instrumentId());
        assertFalse(ticks.get(0).option());
    }

    @Test
    void filtersByPrefix() throws Exception {
        List<ReplayTick> ticks = new ArrayList<>();
        ReplayStats stats = new U50CsvReplayReader(
            FIXTURE, Set.of(), Set.of("ad2605"), 0, 0, 0).replay(ticks::add);

        assertEquals(43, stats.total());
        assertEquals(43, ticks.size());
        assertEquals(57, stats.filtered());
        assertTrue(ticks.stream().allMatch(t -> t.instrumentId().startsWith("ad2605")));
    }

    @Test
    void filtersByTimeWindow() throws Exception {
        long at = U50CsvParser.epochNanos("2026-03-17 20:59:01.061");
        List<ReplayTick> ticks = new ArrayList<>();
        ReplayStats stats = new U50CsvReplayReader(
            FIXTURE, Set.of(), Set.of(), 0, at, at).replay(ticks::add);

        assertEquals(47, stats.total());
        assertEquals(47, ticks.size());
        assertTrue(ticks.stream().allMatch(t -> t.timestampNanos() == at));
    }

    @Test
    void respectsLimit() throws Exception {
        List<ReplayTick> ticks = new ArrayList<>();
        ReplayStats stats = new U50CsvReplayReader(FIXTURE, Set.of(), 10).replay(ticks::add);
        assertEquals(10, stats.total());
        assertEquals(10, ticks.size());
    }

    @Test
    void countsMalformedRows(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("bad.csv");
        Files.writeString(file, """
            InstrumentID,TradingDay,LocalTime,TradeDate,LastPrice,Turnover,OpenInterest,Volume,VolumeMultiple,
            bad,row
            """);
        ReplayStats stats = new U50CsvReplayReader(file, Set.of(), 0).replay(t -> {
        });
        assertEquals(1, stats.malformed());
        assertEquals(0, stats.total());
    }
}
