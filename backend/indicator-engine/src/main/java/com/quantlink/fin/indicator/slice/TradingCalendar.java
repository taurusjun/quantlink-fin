package com.quantlink.fin.indicator.slice;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Set;

/**
 * Trading-day attribution for Chinese futures day/night sessions.
 *
 * <p>Night session (>= 20:00) belongs to the next business day. Ticks before
 * 03:00 belong to the calendar date if it is a business day, otherwise to the
 * next business day (e.g. Saturday 01:00 from Friday night -> Monday).</p>
 */
public final class TradingCalendar {
    private static final LocalTime NIGHT_START = LocalTime.of(20, 0);
    private static final LocalTime NIGHT_END = LocalTime.of(3, 0);
    private final Set<LocalDate> holidays;

    public TradingCalendar(Set<LocalDate> holidays) {
        this.holidays = new HashSet<>(holidays);
    }

    public LocalDate tradingDay(LocalDateTime eventTime) {
        LocalDate date = eventTime.toLocalDate();
        LocalTime time = eventTime.toLocalTime();
        if (!time.isBefore(NIGHT_START)) {
            return nextBusinessDay(date);
        }
        if (time.isBefore(NIGHT_END)) {
            return isBusinessDay(date) ? date : nextBusinessDay(date);
        }
        return isBusinessDay(date) ? date : nextBusinessDay(date);
    }

    public boolean isBusinessDay(LocalDate date) {
        DayOfWeek day = date.getDayOfWeek();
        return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY
            && !holidays.contains(date);
    }

    public LocalDate nextBusinessDay(LocalDate date) {
        LocalDate next = date.plusDays(1);
        while (!isBusinessDay(next)) {
            next = next.plusDays(1);
        }
        return next;
    }

    public LocalTime dayClose() {
        return LocalTime.of(15, 0);
    }

    public LocalTime nightClose() {
        return LocalTime.of(2, 30);
    }
}
