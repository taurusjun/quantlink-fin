package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Resolves day/night trading sessions for an instrument. */
@Service
public class InstrumentSessionService {
    private final InstrumentSessionMapper mapper;

    public InstrumentSessionService(InstrumentSessionMapper mapper) {
        this.mapper = mapper;
    }

    public List<Map<String, Object>> sessions(String instrumentId) {
        List<Map<String, Object>> rows = mapper.findSessions(instrumentId);
        if (!rows.isEmpty()) {
            return rows;
        }
        return defaults(mapper.findExchange(instrumentId));
    }

    private List<Map<String, Object>> defaults(String exchange) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(session("DAY",
            "CFFEX".equals(exchange) ? "09:30" : "09:00",
            "15:00"));
        if (exchange != null) {
            if (List.of("SHFE", "INE").contains(exchange)) {
                out.add(session("NIGHT", "21:00", "02:30"));
            } else if (List.of("DCE", "CZCE", "GFEX").contains(exchange)) {
                out.add(session("NIGHT", "21:00", "23:00"));
            }
        }
        return out;
    }

    private static Map<String, Object> session(String type, String start, String end) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("session_type", type);
        row.put("start_time", start);
        row.put("end_time", end);
        return row;
    }
}
