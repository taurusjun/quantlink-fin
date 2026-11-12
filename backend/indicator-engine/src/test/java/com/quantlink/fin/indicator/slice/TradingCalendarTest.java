package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradingCalendarTest {
    private static final LocalDate THU = LocalDate.of(2026, 11, 12);
    private static final LocalDate FRI = LocalDate.of(2026, 11, 13);
    private static final LocalDate MON = LocalDate.of(2026, 11, 16);
    private static final TradingCalendar CAL = new TradingCalendar(Set.of());

    @Test
    void daySessionBelongsToSameTradingDay() {
        assertEquals(THU, CAL.tradingDay(LocalDateTime.of(THU, java.time.LocalTime.of(9, 0))));
        assertEquals(THU, CAL.tradingDay(LocalDateTime.of(THU, java.time.LocalTime.of(15, 0))));
        assertEquals(THU, CAL.tradingDay(LocalDateTime.of(THU, java.time.LocalTime.of(15, 0, 0, 1))));
    }

    @Test
    void nightSessionBelongsToNextBusinessDay() {
        assertEquals(FRI, CAL.tradingDay(LocalDateTime.of(THU, java.time.LocalTime.of(21, 0))));
        assertEquals(MON, CAL.tradingDay(LocalDateTime.of(FRI, java.time.LocalTime.of(21, 0))));
    }

    @Test
    void afterMidnightBelongsToCurrentBusinessDay() {
        assertEquals(THU, CAL.tradingDay(LocalDateTime.of(THU, java.time.LocalTime.of(2, 30))));
        assertEquals(MON, CAL.tradingDay(LocalDateTime.of(FRI.plusDays(1), java.time.LocalTime.of(1, 0))));
    }

    @Test
    void holidayIsSkipped() {
        LocalDate holiday = LocalDate.of(2026, 11, 16);
        TradingCalendar cal = new TradingCalendar(Set.of(holiday));
        assertFalse(cal.isBusinessDay(holiday));
        assertEquals(LocalDate.of(2026, 11, 17), cal.nextBusinessDay(holiday));
        assertEquals(LocalDate.of(2026, 11, 17),
            cal.tradingDay(LocalDateTime.of(2026, 11, 13, 21, 0)));
    }

    @Test
    void weekendIsNotBusinessDay() {
        assertFalse(CAL.isBusinessDay(LocalDate.of(2026, 11, 14)));
        assertTrue(CAL.isBusinessDay(THU));
        assertEquals(LocalTime.of(15, 0), CAL.dayClose());
        assertEquals(LocalTime.of(2, 30), CAL.nightClose());
    }
}
