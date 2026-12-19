package com.quantlink.fin.runner.volrev;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * Maps a Shanghai local time to the trading day it belongs to, from the
 * exchange calendar: the night session (from 18:00, and past midnight until
 * 06:00) belongs to the next trading day, as on the Chinese futures exchanges.
 */
final class TradingDayClock {
    private final List<LocalDate> days;

    TradingDayClock(List<LocalDate> sortedTradingDays) {
        this.days = List.copyOf(sortedTradingDays);
    }

    /** The trading day of {@code local}; null when the calendar does not cover it. */
    LocalDate tradingDayOf(LocalDateTime local) {
        LocalDate date = local.toLocalDate();
        int hour = local.getHour();
        if (hour >= 18) return after(date);
        if (hour < 6) return after(date.minusDays(1));
        return ordinal(date) >= 0 ? date : null;
    }

    /** Index of {@code day} in the calendar, -1 when it is not a trading day. */
    int ordinal(LocalDate day) {
        if (day == null) return -1;
        int index = Collections.binarySearch(days, day);
        return index >= 0 ? index : -1;
    }

    /** Trading days from {@code from} to {@code to}, both included; -1 when either is off the calendar. */
    int tradingDaysBetween(LocalDate from, LocalDate to) {
        int a = ordinal(from);
        int b = ordinal(to);
        if (a < 0 || b < 0) return -1;
        return b - a + 1;
    }

    /** The first trading day strictly after {@code date}. */
    LocalDate after(LocalDate date) {
        int index = Collections.binarySearch(days, date);
        int next = index >= 0 ? index + 1 : -index - 1;
        return next < days.size() ? days.get(next) : null;
    }
}
