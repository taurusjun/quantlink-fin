package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyBarTest {
    private static final TradingCalendar CAL = new TradingCalendar(Set.of());
    private static final LocalDate THU = LocalDate.of(2026, 11, 12);
    private static final LocalDate FRI = LocalDate.of(2026, 11, 13);
    private static final LocalDate MON = LocalDate.of(2026, 11, 16);

    private static LocalDateTime at(LocalDate day, int hour, int minute) {
        return LocalDateTime.of(day, LocalTime.of(hour, minute));
    }

    @Test
    void dayBarClosesAt1500AndIgnoresLaterTicks() {
        DailyBar bar = new DailyBar(CAL);
        bar.onTick(at(THU, 9, 0), 100);
        bar.onTick(at(THU, 12, 0), 105);
        bar.onTick(at(THU, 14, 59), 99);
        DailyBar.Snapshot closed = bar.onTick(at(THU, 15, 0), 103);
        assertTrue(closed.closed());
        assertEquals(100, closed.open(), 1e-9);
        assertEquals(105, closed.high(), 1e-9);
        assertEquals(99, closed.low(), 1e-9);
        assertEquals(103, closed.close(), 1e-9);

        DailyBar.Snapshot ignored = bar.onTick(at(THU, 15, 0).plusSeconds(1), 999);
        assertEquals(103, ignored.close(), 1e-9);
    }

    @Test
    void nightTicksBelongToNextTradingDay() {
        DailyBar bar = new DailyBar(CAL);
        bar.onTick(at(THU, 21, 0), 100);
        bar.onTick(at(FRI, 1, 0), 101);
        bar.onTick(at(FRI, 2, 30), 102);
        DailyBar.Snapshot snapshot = bar.snapshot();
        assertEquals(FRI, snapshot.tradingDay());
        assertFalse(snapshot.closed());
        assertEquals(102, snapshot.close(), 1e-9);
    }

    @Test
    void fridayNightRollsToMonday() {
        DailyBar bar = new DailyBar(CAL);
        bar.onTick(at(FRI, 21, 0), 100);
        bar.onTick(at(FRI.plusDays(1), 1, 0), 101);
        assertEquals(MON, bar.snapshot().tradingDay());
    }

    @Test
    void holidayNightRollsToFirstTradingDayAfterHoliday() {
        LocalDate holiday = MON;
        TradingCalendar cal = new TradingCalendar(Set.of(holiday));
        DailyBar bar = new DailyBar(cal);
        bar.onTick(at(FRI, 21, 0), 100);
        bar.onTick(at(FRI.plusDays(1), 1, 0), 101);
        assertEquals(LocalDate.of(2026, 11, 17), bar.snapshot().tradingDay());
    }

    @Test
    void partialBarStaysOpenUntilDayClose() {
        DailyBar bar = new DailyBar(CAL);
        bar.onTick(at(THU, 9, 0), 100);
        DailyBar.Snapshot partial = bar.onTick(at(THU, 14, 59), 102);
        assertFalse(partial.closed());
        assertEquals(102, partial.close(), 1e-9);

        DailyBar.Snapshot closed = bar.onTick(at(THU, 15, 0), 103);
        assertTrue(closed.closed());
        assertEquals(103, closed.close(), 1e-9);
    }

    @Test
    void noTicksDoesNotCreateSyntheticBar() {
        DailyBar bar = new DailyBar(CAL);
        assertEquals(null, bar.snapshot());
        assertEquals(null, bar.close(at(THU, 15, 0)));
    }
}
