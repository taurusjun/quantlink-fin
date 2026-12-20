package com.quantlink.fin.runtime.panel;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

/**
 * When a product's futures should be ticking, from its trading sessions and
 * the trading calendar.
 *
 * <p>Ticks are expected inside the continuous trading phases only: not in the
 * opening call auction, not in the 10:15 break, not at lunch. A night session
 * belongs to the next trading day, and the exchanges skip it on the evening
 * before a holiday.</p>
 */
public final class TradingSessions {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalTime NIGHT_CLOSE = LocalTime.of(2, 30);
    private static final LocalTime NIGHT_EVENING = LocalTime.of(20, 0);

    /** One phase of the day as the trader sees it; {@code start}/{@code end} are local wall-clock times. */
    public record Phase(String type, LocalTime start, LocalTime end, boolean tradable) {
        /** Continuous trading, as opposed to a call auction or a break. */
        public boolean continuous() {
            return tradable && !type.endsWith("AUCTION");
        }
    }

    private final List<Phase> phases;
    private final Set<LocalDate> tradingDays;

    public TradingSessions(List<Phase> phases, Set<LocalDate> tradingDays) {
        this.phases = List.copyOf(phases);
        this.tradingDays = Set.copyOf(tradingDays);
    }

    /**
     * The trading day this moment belongs to, or null when no session runs
     * then: a weekend, a holiday, or an evening without a night session.
     */
    public LocalDate tradingDayOf(ZonedDateTime now) {
        LocalDate date = now.toLocalDate();
        LocalTime time = now.toLocalTime();
        if (time.isBefore(NIGHT_CLOSE)) {
            return nightOf(date.minusDays(1));
        }
        if (!time.isBefore(NIGHT_EVENING)) {
            return nightOf(date);
        }
        return tradingDays.contains(date) ? date : null;
    }

    /**
     * True when futures should be ticking at this moment: inside a continuous
     * phase, after the first {@code graceMs} of it, on a day that has the session.
     */
    public boolean expectTicks(ZonedDateTime now, long graceMs) {
        if (tradingDayOf(now) == null) return false;
        return sinceContinuousStart(phases, now.toLocalTime()) >= graceMs;
    }

    /**
     * Milliseconds since the continuous phase containing {@code time} began,
     * or -1 outside continuous trading (call auction, break, lunch, closed).
     * A night phase that crosses midnight counts from its evening start.
     */
    public static long sinceContinuousStart(List<Phase> phases, LocalTime time) {
        for (Phase phase : phases) {
            if (!phase.continuous() || !within(time, phase.start(), phase.end())) continue;
            long elapsed = (time.toNanoOfDay() - phase.start().toNanoOfDay()) / 1_000_000L;
            return elapsed >= 0 ? elapsed : elapsed + 86_400_000L;
        }
        return -1;
    }

    /** The night session that starts on the evening of {@code day}, as the trading day it belongs to. */
    private LocalDate nightOf(LocalDate evening) {
        if (!tradingDays.contains(evening)) return null;
        LocalDate next = nextTradingDayAfter(evening);
        if (next == null) return null;
        // the exchanges skip the night session before a holiday
        for (LocalDate day = evening.plusDays(1); day.isBefore(next); day = day.plusDays(1)) {
            if (!tradingDays.contains(day) && !weekend(day)) return null;
        }
        return next;
    }

    private LocalDate nextTradingDayAfter(LocalDate day) {
        return tradingDays.stream().filter(candidate -> candidate.isAfter(day))
            .min(LocalDate::compareTo).orElse(null);
    }

    /** The last trading day before {@code day}; {@code day} itself when the calendar has none. */
    public LocalDate previousTradingDay(LocalDate day) {
        return tradingDays.stream().filter(candidate -> candidate.isBefore(day))
            .max(LocalDate::compareTo).orElse(day);
    }

    private static boolean weekend(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /** Handles phases that cross midnight, such as 21:00 to 02:30. */
    private static boolean within(LocalTime time, LocalTime start, LocalTime end) {
        if (end.isAfter(start)) return !time.isBefore(start) && time.isBefore(end);
        return !time.isBefore(start) || time.isBefore(end);
    }
}
