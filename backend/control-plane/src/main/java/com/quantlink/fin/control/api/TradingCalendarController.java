package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.control.market.InstrumentSessionService;
import com.quantlink.fin.control.market.TradingCalendarService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/calendar")
public class TradingCalendarController {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final TradingCalendarService calendar;
    private final InstrumentSessionService sessionService;
    private final ApiMapper apiMapper;

    public TradingCalendarController(TradingCalendarService calendar,
                                     InstrumentSessionService sessionService,
                                     ApiMapper apiMapper) {
        this.calendar = calendar;
        this.sessionService = sessionService;
        this.apiMapper = apiMapper;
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

    /**
     * Intraday session clock used by the shell. It distinguishes auction,
     * continuous trading, the 10:15-10:30 break and the lunch break; a
     * non-trading state is surfaced explicitly to the trader.
     */
    @GetMapping("/session-clock")
    public Map<String, Object> sessionClock(
        @RequestParam(defaultValue = "au2612") String instrumentId) {
        LocalDateTime now = LocalDateTime.now(ZONE);
        LocalTime nowTime = now.toLocalTime();
        boolean tradingDay = calendar.tradingDayAllowedNow();
        List<Map<String, Object>> rows = new ArrayList<>();
        InstrumentSessionService.Phase active = null;
        LocalDateTime activeCloseAt = null;
        for (InstrumentSessionService.Phase phase : sessionService.phases(instrumentId)) {
            boolean matches = phase.end().isAfter(phase.start())
                ? (!nowTime.isBefore(phase.start()) && nowTime.isBefore(phase.end()))
                : (!nowTime.isBefore(phase.start()) || nowTime.isBefore(phase.end()));
            LocalDateTime closeAt = null;
            if (matches) {
                closeAt = now.toLocalDate().atTime(phase.end());
                if (!phase.end().isAfter(phase.start()) && !nowTime.isBefore(phase.start())) {
                    closeAt = closeAt.plusDays(1);
                }
                if (active == null || (phase.tradable() && !active.tradable())) {
                    active = phase;
                    activeCloseAt = closeAt;
                }
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("type", phase.type());
            view.put("label", phase.label());
            view.put("start", phase.start().format(TIME));
            view.put("end", phase.end().format(TIME));
            view.put("active", matches);
            view.put("tradable", phase.tradable());
            view.put("minutesToClose", matches && closeAt != null
                ? Math.max(0, Duration.between(now, closeAt).toMinutes()) : null);
            view.put("closeAt", closeAt == null ? null : closeAt.toString());
            rows.add(view);
        }
        boolean trading = tradingDay && active != null && active.tradable();
        String activeLabel = active == null ? null : active.label();
        Long minutesToClose = trading && activeCloseAt != null
            ? Math.max(0, Duration.between(now, activeCloseAt).toMinutes()) : null;
        String nextOpen = null;
        String nextOpenLabel = null;
        LocalDateTime nextOpenAt = null;
        for (InstrumentSessionService.Phase phase : sessionService.phases(instrumentId)) {
            if (!phase.tradable()) continue;
            LocalDateTime candidate = now.toLocalDate().atTime(phase.start());
            if (!candidate.isAfter(now)) candidate = candidate.plusDays(1);
            if (nextOpenAt == null || candidate.isBefore(nextOpenAt)) {
                nextOpenAt = candidate;
                nextOpen = phase.start().format(TIME);
                nextOpenLabel = phase.label();
            }
        }
        String message;
        if (!tradingDay) {
            TradingCalendarService.Status status = calendar.status();
            message = "休市 · 下一交易日 "
                + (status.nextTradingDay() == null || status.nextTradingDay().isBlank()
                    ? "—" : status.nextTradingDay());
        } else if (!trading) {
            if (active != null && !active.tradable()) {
                message = active.label() + " " + active.start().format(TIME)
                    + "-" + active.end().format(TIME) + "，当前不可交易";
            } else {
                message = "非交易时间 · 下一开盘 "
                    + (nextOpen == null ? "—" : nextOpen + " " + nextOpenLabel);
            }
        } else {
            message = activeLabel + " " + active.end().format(TIME)
                + " 收盘，剩余 " + minutesToClose + " 分钟";
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("now", now.toString());
        result.put("instrumentId", instrumentId);
        result.put("sessions", rows);
        result.put("activeSession", active == null ? null : active.type());
        result.put("activeLabel", activeLabel);
        result.put("trading", trading);
        result.put("tradingDay", tradingDay);
        result.put("closed", !trading);
        result.put("minutesToClose", minutesToClose);
        result.put("nextOpen", nextOpen);
        result.put("nextOpenLabel", nextOpenLabel);
        result.put("message", message);
        return result;
    }

    /**
     * Post-close query: the management plane reads the stored authoritative
     * positions/account snapshots; it does not recompute positions here.
     */
    @GetMapping("/post-close")
    public Map<String, Object> postClose(@RequestParam(required = false) String accountId) {
        List<Map<String, Object>> accounts = apiMapper.listAccounts();
        List<Map<String, Object>> positions = apiMapper.listPositions();
        if (accountId != null && !accountId.isBlank()) {
            accounts = accounts.stream()
                .filter(row -> accountId.equals(String.valueOf(row.get("id"))))
                .toList();
            positions = positions.stream()
                .filter(row -> accountId.equals(String.valueOf(row.get("account_id"))))
                .toList();
        }
        positions = positions.stream()
            .filter(row -> number(row.get("long_qty")) != 0 || number(row.get("short_qty")) != 0)
            .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("asOf", LocalDateTime.now(ZONE).toString());
        result.put("accountId", accountId == null ? "" : accountId);
        result.put("accounts", accounts);
        result.put("positions", positions);
        result.put("positionCount", positions.size());
        result.put("source", "STORED");
        result.put("sessions", sessionService.sessions("au2612").stream()
            .map(row -> {
                String type = String.valueOf(row.get("session_type"));
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("type", type);
                view.put("label", "NIGHT".equals(type) ? "夜盘" : "日盘");
                view.put("start", String.valueOf(row.get("start_time")));
                view.put("end", String.valueOf(row.get("end_time")));
                view.put("active", false);
                return view;
            })
            .toList());
        return result;
    }

    @GetMapping("/month")
    public TradingCalendarService.Month month(
        @RequestParam(required = false) Integer year,
        @RequestParam(required = false) Integer month) {
        LocalDate today = LocalDate.now(ZONE);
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

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static LocalTime parse(String value) {
        try {
            return LocalTime.parse(value.length() > 5 ? value.substring(0, 5) : value, TIME);
        } catch (Exception ex) {
            return null;
        }
    }
}
