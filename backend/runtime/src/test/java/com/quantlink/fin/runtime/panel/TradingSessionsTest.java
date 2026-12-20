package com.quantlink.fin.runtime.panel;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradingSessionsTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long GRACE = 5_000;

    /** A Tuesday and the days around it; Wednesday 2026-12-09 is treated as a holiday in some tests. */
    private static final LocalDate TUESDAY = LocalDate.of(2026, 12, 8);
    private static final LocalDate WEDNESDAY = LocalDate.of(2026, 12, 9);
    private static final LocalDate THURSDAY = LocalDate.of(2026, 12, 10);
    private static final LocalDate FRIDAY = LocalDate.of(2026, 12, 11);
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);

    /** Sessions of a SHFE metal: day session and a night session until 02:30. */
    private static final List<TradingSessions.Phase> SHFE_METAL = List.of(
        new TradingSessions.Phase("DAY_AUCTION", LocalTime.of(8, 55), LocalTime.of(9, 0), true),
        new TradingSessions.Phase("DAY_AM", LocalTime.of(9, 0), LocalTime.of(10, 15), true),
        new TradingSessions.Phase("DAY_BREAK", LocalTime.of(10, 15), LocalTime.of(10, 30), false),
        new TradingSessions.Phase("DAY_LATE_AM", LocalTime.of(10, 30), LocalTime.of(11, 30), true),
        new TradingSessions.Phase("DAY_PM", LocalTime.of(13, 30), LocalTime.of(15, 0), true),
        new TradingSessions.Phase("NIGHT_AUCTION", LocalTime.of(20, 55), LocalTime.of(21, 0), true),
        new TradingSessions.Phase("NIGHT", LocalTime.of(21, 0), LocalTime.of(2, 30), true));

    private static ZonedDateTime at(LocalDate day, int hour, int minute, int second) {
        return day.atTime(hour, minute, second).atZone(ZONE);
    }

    private static TradingSessions sessions(Set<LocalDate> tradingDays) {
        return new TradingSessions(SHFE_METAL, tradingDays);
    }

    @Test
    void ticksAreExpectedOnlyInsideContinuousPhases() {
        TradingSessions sessions = sessions(Set.of(TUESDAY));
        assertTrue(sessions.expectTicks(at(TUESDAY, 9, 0, 6), GRACE));
        assertTrue(sessions.expectTicks(at(TUESDAY, 10, 14, 59), GRACE));
        assertTrue(sessions.expectTicks(at(TUESDAY, 10, 30, 6), GRACE));
        assertTrue(sessions.expectTicks(at(TUESDAY, 14, 59, 59), GRACE));
        // call auctions, the morning break, lunch and the night before the open
        assertFalse(sessions.expectTicks(at(TUESDAY, 8, 57, 0), GRACE));
        assertFalse(sessions.expectTicks(at(TUESDAY, 10, 20, 0), GRACE));
        assertFalse(sessions.expectTicks(at(TUESDAY, 12, 0, 0), GRACE));
        assertFalse(sessions.expectTicks(at(TUESDAY, 15, 0, 1), GRACE));
    }

    @Test
    void theFirstSecondsOfAPhaseAreAGracePeriod() {
        TradingSessions sessions = sessions(Set.of(TUESDAY));
        assertFalse(sessions.expectTicks(at(TUESDAY, 9, 0, 0), GRACE));
        assertFalse(sessions.expectTicks(at(TUESDAY, 9, 0, 4), GRACE));
        assertTrue(sessions.expectTicks(at(TUESDAY, 9, 0, 5), GRACE));
    }

    @Test
    void theNightSessionCrossesMidnightAndBelongsToTheNextTradingDay() {
        Set<LocalDate> days = Set.of(TUESDAY, WEDNESDAY);
        TradingSessions sessions = sessions(days);
        assertTrue(sessions.expectTicks(at(TUESDAY, 21, 0, 6), GRACE));
        assertTrue(sessions.expectTicks(at(WEDNESDAY, 1, 0, 0), GRACE));
        assertTrue(sessions.expectTicks(at(WEDNESDAY, 2, 29, 59), GRACE));
        assertFalse(sessions.expectTicks(at(WEDNESDAY, 2, 30, 0), GRACE));
        assertEquals(WEDNESDAY, sessions.tradingDayOf(at(TUESDAY, 21, 30, 0)));
        assertEquals(WEDNESDAY, sessions.tradingDayOf(at(WEDNESDAY, 1, 30, 0)));
        assertEquals(TUESDAY, sessions.tradingDayOf(at(TUESDAY, 10, 0, 0)));
    }

    @Test
    void aFridayNightBelongsToMonday() {
        Set<LocalDate> days = Set.of(FRIDAY, MONDAY);
        TradingSessions sessions = sessions(days);
        assertEquals(MONDAY, sessions.tradingDayOf(at(FRIDAY, 21, 30, 0)));
        assertEquals(MONDAY, sessions.tradingDayOf(at(FRIDAY.plusDays(1), 1, 30, 0)));
        assertTrue(sessions.expectTicks(at(FRIDAY, 21, 30, 0), GRACE));
        // Sunday evening has no session
        assertNull(sessions.tradingDayOf(at(FRIDAY.plusDays(2), 21, 30, 0)));
        assertFalse(sessions.expectTicks(at(FRIDAY.plusDays(2), 21, 30, 0), GRACE));
    }

    @Test
    void thereIsNoNightSessionBeforeAHoliday() {
        // Tuesday evening would run into Wednesday, but Wednesday is a holiday
        Set<LocalDate> days = Set.of(TUESDAY, THURSDAY);
        TradingSessions sessions = sessions(days);
        assertNull(sessions.tradingDayOf(at(TUESDAY, 21, 30, 0)));
        assertFalse(sessions.expectTicks(at(TUESDAY, 21, 30, 0), GRACE));
        assertFalse(sessions.expectTicks(at(WEDNESDAY, 1, 30, 0), GRACE));
        // and nothing at all on the holiday itself
        assertFalse(sessions.expectTicks(at(WEDNESDAY, 10, 0, 0), GRACE));
        assertTrue(sessions.expectTicks(at(THURSDAY, 10, 0, 0), GRACE));
    }

    @Test
    void sinceContinuousStartCountsFromEachOpenAndBreak() {
        assertEquals(-1, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(8, 58)));
        assertEquals(0, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(9, 0)));
        assertEquals(-1, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(10, 20)));
        assertEquals(30_000, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(10, 30, 30)));
        assertEquals(-1, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(12, 0)));
        assertEquals(60_000, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(13, 31)));
        // past midnight the night phase counts from 21:00
        assertEquals(4 * 3_600_000L, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(1, 0)));
        assertEquals(-1, TradingSessions.sinceContinuousStart(SHFE_METAL, LocalTime.of(2, 30)));
    }
}
