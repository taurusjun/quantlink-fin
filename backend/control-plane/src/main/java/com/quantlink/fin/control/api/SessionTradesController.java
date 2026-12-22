package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.control.market.TradingCalendarService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A chain's fills since the current session began (docs/architecture/33 §9). The desk starts twice
 * a day, before the day and the night opening; each scheduled start begins a session, and a restart
 * in between does not. The fills are read as the execution stream stored them.
 */
@RestController
public class SessionTradesController {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HHmm");
    private static final int LIMIT = 1_000;

    private final ApiMapper mapper;
    private final TradingCalendarService calendar;
    private final LocalTime dayStart;
    private final LocalTime nightStart;

    /** The same variables and defaults as deploy/option-panel-session, which does the starting. */
    @Autowired
    public SessionTradesController(ApiMapper mapper, TradingCalendarService calendar,
                                   @Value("${QF_PANEL_DAY_START:845}") int dayStart,
                                   @Value("${QF_PANEL_NIGHT_START:2045}") int nightStart) {
        this.mapper = mapper;
        this.calendar = calendar;
        this.dayStart = LocalTime.parse(String.format("%04d", dayStart), HHMM);
        this.nightStart = LocalTime.parse(String.format("%04d", nightStart), HHMM);
    }

    @GetMapping("/api/v1/option-panel/{chainId}/session-trades")
    public Map<String, Object> trades(@PathVariable String chainId,
                                      @RequestParam(required = false) String strategyId) {
        return trades(chainId, strategyId, LocalDateTime.now(ZONE));
    }

    Map<String, Object> trades(String chainId, String strategyId, LocalDateTime now) {
        LocalDateTime start;
        LocalDateTime next;
        try {
            start = calendar.sessionStart(now, dayStart, nightStart);
            next = calendar.nextSessionStart(now, dayStart, nightStart);
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
        }
        String strategy = strategyId == null || strategyId.isBlank() ? null : strategyId;
        Timestamp from = Timestamp.from(start.atZone(ZONE).toInstant());
        List<Map<String, Object>> items = mapper.sessionTrades(from, strategy, chainId, LIMIT);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chainId", chainId);
        out.put("sessionStart", from.getTime());
        out.put("nextSessionStart", next == null ? null : next.atZone(ZONE).toInstant().toEpochMilli());
        out.put("items", items);
        out.put("truncated", items.size() == LIMIT);
        return out;
    }
}
