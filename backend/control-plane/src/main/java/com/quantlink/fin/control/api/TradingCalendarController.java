package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.TradingCalendarService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/calendar")
public class TradingCalendarController {
    private final TradingCalendarService calendar;

    public TradingCalendarController(TradingCalendarService calendar) {
        this.calendar = calendar;
    }

    @PostMapping("/reload")
    public TradingCalendarService.Status reload() {
        calendar.reload();
        return calendar.status();
    }

    @GetMapping("/status")
    public TradingCalendarService.Status status() {
        return calendar.status();
    }

    @GetMapping("/month")
    public TradingCalendarService.Month month(
        @RequestParam(required = false) Integer year,
        @RequestParam(required = false) Integer month) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        return calendar.month(year == null ? today.getYear() : year,
            month == null ? today.getMonthValue() : month);
    }

    @GetMapping("/upcoming")
    public List<Map<String, Object>> upcoming(@RequestParam(defaultValue = "10") int limit) {
        return calendar.upcoming(limit).stream()
            .map(day -> Map.<String, Object>of(
                "date", day.toString(),
                "weekday", day.getDayOfWeek().name()))
            .toList();
    }
}
