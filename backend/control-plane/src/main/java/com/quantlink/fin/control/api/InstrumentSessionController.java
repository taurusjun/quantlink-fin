package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import com.quantlink.fin.control.mapper.TradingSessionOverrideMapper;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/instruments/{id}/sessions")
public class InstrumentSessionController {
    public record SessionRequest(String sessionType, String startTime, String endTime) {
    }

    public record OverrideRequest(Boolean enabled, String startTime, String endTime, String reason) {
    }

    private final InstrumentSessionMapper mapper;
    private final TradingSessionOverrideMapper overrideMapper;

    public InstrumentSessionController(InstrumentSessionMapper mapper,
                                       TradingSessionOverrideMapper overrideMapper) {
        this.mapper = mapper;
        this.overrideMapper = overrideMapper;
    }

    @GetMapping
    public List<Map<String, Object>> get(@PathVariable String id) {
        return mapper.findSessions(id);
    }

    @PutMapping
    @Transactional
    public List<Map<String, Object>> update(@PathVariable String id,
                                            @RequestBody List<SessionRequest> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "at least one session is required");
        }
        mapper.deleteForInstrument(id);
        for (SessionRequest session : sessions) {
            String type = session.sessionType() == null ? "" : session.sessionType().trim().toUpperCase();
            if (!type.equals("DAY") && !type.equals("NIGHT")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "sessionType must be DAY or NIGHT");
            }
            String start = time(session.startTime(), "startTime");
            String end = time(session.endTime(), "endTime");
            mapper.insertSession(id, type, start, end);
        }
        return mapper.findSessions(id);
    }

    @GetMapping("/overrides")
    public List<Map<String, Object>> overrides(
        @PathVariable String id,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return overrideMapper.list(id, from, to);
    }

    @PutMapping("/overrides/{date}/{sessionType}")
    @Transactional
    public Map<String, Object> saveOverride(
        @PathVariable String id,
        @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
        @PathVariable String sessionType,
        @RequestBody OverrideRequest request,
        Principal principal) {
        String type = sessionType == null ? "" : sessionType.trim().toUpperCase();
        if (!type.equals("DAY") && !type.equals("NIGHT")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sessionType must be DAY or NIGHT");
        }
        String start = optionalTime(request.startTime(), "startTime");
        String end = optionalTime(request.endTime(), "endTime");
        boolean enabled = request.enabled() == null || request.enabled();
        overrideMapper.upsert(id, date, type, enabled, start, end,
            request.reason() == null ? "" : request.reason(),
            principal == null ? "system" : principal.getName());
        return overrideMapper.find(id, date, type);
    }

    @DeleteMapping("/overrides/{date}/{sessionType}")
    @Transactional
    public Map<String, Object> resetOverride(
        @PathVariable String id,
        @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
        @PathVariable String sessionType) {
        overrideMapper.delete(id, date, sessionType.toUpperCase());
        return Map.of("instrumentId", id, "date", date.toString(),
            "sessionType", sessionType.toUpperCase(), "reset", true);
    }

    private static String optionalTime(String value, String field) {
        if (value == null || value.isBlank()) return null;
        return time(value, field);
    }

    private static String time(String value, String field) {
        if (value == null || !value.matches("\\d{2}:\\d{2}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                field + " must be HH:mm");
        }
        return value;
    }
}
