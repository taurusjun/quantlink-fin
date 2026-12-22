package com.quantlink.fin.control.market;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Ports quantlink-trading's trading_days.txt gate:
 * one YYYYMMDD per line, ascending, holidays = weekdays not present.
 */
@Service
public class TradingCalendarService {
    public record Status(
        boolean available,
        String error,
        String today,
        boolean todayTradingDay,
        String nextTradingDay,
        Long nextGapDays,
        boolean nightSessionOk,
        String firstDay,
        String lastDay,
        int totalDays,
        boolean expired
    ) {
    }

    public record Day(LocalDate date, boolean trading, boolean weekend, boolean holiday,
                      boolean today, boolean past) {
    }

    public record Month(int year, int month, List<Day> days) {
    }

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** Longer than the longest holiday. */
    private static final int SESSION_SPAN_DAYS = 20;
    private final String configuredPath;
    private volatile Set<LocalDate> days = Set.of();
    private volatile String error = "";

    public TradingCalendarService(@Value("${qf.calendar.file:}") String configuredPath) {
        this.configuredPath = configuredPath == null ? "" : configuredPath;
    }

    @PostConstruct
    public void load() {
        try (InputStream input = open()) {
            if (input == null) {
                error = "trading_days.txt not found";
                return;
            }
            Set<LocalDate> parsed = new TreeSet<>();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String value = line.trim();
                    if (!value.matches("\\d{8}")) {
                        continue;
                    }
                    parsed.add(LocalDate.of(
                        Integer.parseInt(value.substring(0, 4)),
                        Integer.parseInt(value.substring(4, 6)),
                        Integer.parseInt(value.substring(6, 8))));
                }
            }
            days = Set.copyOf(parsed);
            if (days.isEmpty()) {
                error = "trading_days.txt is empty";
            }
        } catch (Exception ex) {
            error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
    }

    private InputStream open() throws IOException {
        if (!configuredPath.isBlank()) {
            return Files.newInputStream(Path.of(configuredPath));
        }
        return getClass().getResourceAsStream("/trading_days.txt");
    }

    public synchronized void reload() {
        load();
    }

    public Status status() {
        if (days.isEmpty()) {
            return new Status(false, error, LocalDate.now(ZONE).toString(),
                false, "", null, false, "", "", 0, true);
        }
        List<LocalDate> sorted = new ArrayList<>(new TreeSet<>(days));
        LocalDate today = LocalDate.now(ZONE);
        LocalDate first = sorted.get(0);
        LocalDate last = sorted.get(sorted.size() - 1);
        boolean todayTrading = days.contains(today);
        LocalDate next = sorted.stream().filter(day -> day.isAfter(today)).findFirst().orElse(null);
        Long gap = next == null ? null : ChronoUnit.DAYS.between(today, next);
        boolean nightOk = todayTrading && gap != null && gap <= 3;
        boolean expired = last.isBefore(today);
        return new Status(true, "", today.toString(), todayTrading,
            next == null ? "" : next.toString(), gap, nightOk,
            first.toString(), last.toString(), sorted.size(), expired);
    }

    /**
     * The latest scheduled start of a trading session at or before {@code now}: the day start of a
     * trading day, or its night start when a night session follows (no holiday right after it).
     */
    public LocalDateTime sessionStart(LocalDateTime now, LocalTime dayStart, LocalTime nightStart) {
        LocalDateTime latest = null;
        for (LocalDateTime start : sessionStarts(now.toLocalDate().minusDays(SESSION_SPAN_DAYS),
            now.toLocalDate(), dayStart, nightStart)) {
            if (!start.isAfter(now)) latest = start;
        }
        if (latest == null) throw new IllegalStateException("no trading session in the calendar before " + now);
        return latest;
    }

    /** The first scheduled start after {@code now}, null when the calendar does not reach it. */
    public LocalDateTime nextSessionStart(LocalDateTime now, LocalTime dayStart, LocalTime nightStart) {
        for (LocalDateTime start : sessionStarts(now.toLocalDate(),
            now.toLocalDate().plusDays(SESSION_SPAN_DAYS), dayStart, nightStart)) {
            if (start.isAfter(now)) return start;
        }
        return null;
    }

    /** Every scheduled start from {@code from} to {@code to}, ascending. */
    private List<LocalDateTime> sessionStarts(LocalDate from, LocalDate to, LocalTime dayStart, LocalTime nightStart) {
        if (days.isEmpty()) throw new IllegalStateException("trading calendar unavailable: " + error);
        List<LocalDateTime> out = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (!days.contains(day)) continue;
            out.add(day.atTime(dayStart));
            LocalDate date = day;
            // as status(): Friday's night session runs, the one before a holiday does not
            boolean night = days.stream().anyMatch(next -> next.isAfter(date) && !next.isAfter(date.plusDays(3)));
            if (night) out.add(day.atTime(nightStart));
        }
        return out;
    }

    /** CTP night session belongs to the next trading day. */
    public LocalDate tradingDayFor(java.time.LocalDateTime now) {
        if (days.isEmpty()) {
            throw new IllegalStateException("trading calendar unavailable: " + error);
        }
        LocalDate date = now.toLocalDate();
        java.time.LocalTime time = now.toLocalTime();
        boolean afterMidnightNight = time.isBefore(java.time.LocalTime.of(2, 30));
        boolean beforeNightClose = !time.isBefore(java.time.LocalTime.of(20, 0));
        LocalDate base = afterMidnightNight ? date.minusDays(1) : date;
        if (beforeNightClose || afterMidnightNight) {
            return nextAfter(base);
        }
        return days.contains(base) ? base : nextAfter(base);
    }

    private LocalDate nextAfter(LocalDate base) {
        return days.stream().sorted().filter(day -> day.isAfter(base)).findFirst()
            .orElseThrow(() -> new IllegalStateException("no trading day after " + base));
    }

    public LocalDate tradingDayForNow() {
        return tradingDayFor(java.time.LocalDateTime.now(ZONE));
    }

    /** True while the current exchange session may open risk, including night. */
    public boolean tradingDayAllowedNow() {
        if (days.isEmpty()) return false;
        java.time.LocalDateTime now = java.time.LocalDateTime.now(ZONE);
        LocalDate date = now.toLocalDate();
        java.time.LocalTime time = now.toLocalTime();
        if (time.isBefore(java.time.LocalTime.of(2, 30))) {
            LocalDate previous = date.minusDays(1);
            if (!days.contains(previous)) return false;
            LocalDate next = days.stream().sorted().filter(day -> day.isAfter(previous))
                .findFirst().orElse(null);
            return next != null && ChronoUnit.DAYS.between(previous, next) <= 3;
        }
        if (!time.isBefore(java.time.LocalTime.of(20, 0))) {
            if (!days.contains(date)) return false;
            LocalDate next = days.stream().sorted().filter(day -> day.isAfter(date))
                .findFirst().orElse(null);
            return next != null && ChronoUnit.DAYS.between(date, next) <= 3;
        }
        return days.contains(date);
    }

    public Month month(int year, int month) {
        YearMonth yearMonth = YearMonth.of(year, month);
        LocalDate today = LocalDate.now(ZONE);
        List<Day> result = new ArrayList<>();
        for (int d = 1; d <= yearMonth.lengthOfMonth(); d++) {
            LocalDate date = yearMonth.atDay(d);
            DayOfWeek weekday = date.getDayOfWeek();
            boolean weekend = weekday == DayOfWeek.SATURDAY || weekday == DayOfWeek.SUNDAY;
            boolean trading = days.contains(date);
            result.add(new Day(date, trading, weekend,
                !weekend && !trading, date.equals(today), date.isBefore(today)));
        }
        return new Month(year, month, result);
    }

    public List<LocalDate> upcoming(int limit) {
        LocalDate today = LocalDate.now(ZONE);
        return days.stream()
            .filter(day -> !day.isBefore(today))
            .sorted()
            .limit(Math.max(1, Math.min(limit, 60)))
            .toList();
    }
}
