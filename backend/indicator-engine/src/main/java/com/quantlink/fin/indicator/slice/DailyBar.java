package com.quantlink.fin.indicator.slice;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Minimal 1d bar state. It keeps the current partial bar and closes only at
 * the day-session close (15:00) of its trading day. Night ticks are attributed
 * by {@link TradingCalendar}; the 02:30 night close is not a 1d bar cut.
 */
public final class DailyBar {
    public record Snapshot(LocalDate tradingDay, double open, double high, double low,
                           double close, boolean closed, LocalDateTime lastEventTime) {
    }

    private final TradingCalendar calendar;
    private LocalDate tradingDay;
    private double open;
    private double high;
    private double low;
    private double close;
    private boolean closed;
    private LocalDateTime lastEventTime;

    public DailyBar(TradingCalendar calendar) {
        this.calendar = Objects.requireNonNull(calendar, "calendar");
    }

    public synchronized Snapshot onTick(LocalDateTime eventTime, double price) {
        if (!Double.isFinite(price) || price <= 0) {
            throw new IllegalArgumentException("price must be finite and > 0");
        }
        LocalDate nextDay = calendar.tradingDay(eventTime);
        if (tradingDay == null || !tradingDay.equals(nextDay)) {
            tradingDay = nextDay;
            open = price;
            high = price;
            low = price;
            close = price;
            closed = false;
        } else if (closed) {
            return snapshot();
        } else if (eventTime.toLocalTime().isAfter(calendar.dayClose())) {
            return snapshot();
        } else {
            high = Math.max(high, price);
            low = Math.min(low, price);
            close = price;
        }
        lastEventTime = eventTime;
        if (nextDay.equals(eventTime.toLocalDate())
            && !eventTime.toLocalTime().isBefore(calendar.dayClose())) {
            closed = true;
        }
        return snapshot();
    }

    public synchronized Snapshot close(LocalDateTime eventTime) {
        if (tradingDay == null) return null;
        if (!eventTime.isBefore(tradingDay.atTime(calendar.dayClose()))) {
            closed = true;
        }
        return snapshot();
    }

    public synchronized void restore(java.time.LocalDate tradingDay, double open, double high,
                                     double low, double close, boolean closed,
                                     LocalDateTime lastEventTime) {
        this.tradingDay = tradingDay;
        this.open = open;
        this.high = high;
        this.low = low;
        this.close = close;
        this.closed = closed;
        this.lastEventTime = lastEventTime;
    }

    public synchronized Snapshot snapshot() {
        if (tradingDay == null) return null;
        return new Snapshot(tradingDay, open, high, low, close, closed, lastEventTime);
    }
}
