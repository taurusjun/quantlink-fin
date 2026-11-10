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
     * Day/night session clock used by the shell to remind traders before the
     * day or night close. Times come from instrument_trading_sessions.
     */
    @GetMapping("/session-clock")
    public Map<String, Object> sessionClock(
        @RequestParam(defaultValue = "au2612") String instrumentId) {
        LocalDateTime now = LocalDateTime.now(ZONE);
        List<Map<String, Object>> rows = new ArrayList<>();
        String activeType = null;
        long activeMinutes = 0;
        String activeEnd = null;
        for (Map<String, Object> session : sessionService.sessions(instrumentId)) {
            String type = String.valueOf(session.get("session_type"));
            LocalTime start = parse(String.valueOf(session.get("start_time")));
            LocalTime end = parse(String.valueOf(session.get("end_time")));
            if (start == null || end == null) continue;
            boolean crossesMidnight = !end.isAfter(start);
            LocalTime nowTime = now.toLocalTime();
            boolean active = crossesMidnight
                ? (!nowTime.isBefore(start) || nowTime.isBefore(end))
                : (!nowTime.isBefore(start) && nowTime.isBefore(end));
            LocalDateTime closeAt = null;
            if (active) {
                closeAt = now.toLocalDate().atTime(end);
                if (crossesMidnight && !nowTime.isBefore(start)) {
                    closeAt = closeAt.plusDays(1);
                }
                long minutes = Math.max(0, Duration.between(now, closeAt).toMinutes());
                if (activeType == null || minutes < activeMinutes) {
                    activeType = type;
                    activeMinutes = minutes;
                    activeEnd = end.format(TIME);
                }
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("type", type);
            view.put("label", "NIGHT".equals(type) ? "夜盘" : "日盘");
            view.put("start", start.format(TIME));
            view.put("end", end.format(TIME));
            view.put("active", active);
            view.put("minutesToClose", active ? Duration.between(now, closeAt).toMinutes() : null);
            view.put("closeAt", closeAt == null ? null : closeAt.toString());
            rows.add(view);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("now", now.toString());
        result.put("instrumentId", instrumentId);
        result.put("sessions", rows);
        result.put("activeSession", activeType);
        result.put("closed", activeType == null);
        result.put("minutesToClose", activeType == null ? null : activeMinutes);
        result.put("message", activeType == null
            ? "已收盘 · 日盘 15:00 / 夜盘以合约配置为准"
            : (("NIGHT".equals(activeType) ? "夜盘" : "日盘")
                + " " + activeEnd + " 收盘，剩余 " + activeMinutes + " 分钟"));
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
