package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/instruments/{id}/sessions")
public class InstrumentSessionController {
    public record SessionRequest(String sessionType, String startTime, String endTime) {
    }

    private final InstrumentSessionMapper mapper;

    public InstrumentSessionController(InstrumentSessionMapper mapper) {
        this.mapper = mapper;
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

    private static String time(String value, String field) {
        if (value == null || !value.matches("\\d{2}:\\d{2}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                field + " must be HH:mm");
        }
        return value;
    }
}
