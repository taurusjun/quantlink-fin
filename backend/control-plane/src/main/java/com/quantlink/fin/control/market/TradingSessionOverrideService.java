package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import com.quantlink.fin.control.mapper.TradingSessionOverrideMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves instrument day/night sessions with optional per-date overrides.
 * Base times are per instrument; a date override may disable a session or
 * replace its start/end for that date only.
 */
@Service
public class TradingSessionOverrideService {
    private final InstrumentSessionMapper sessionMapper;
    private final TradingSessionOverrideMapper overrideMapper;

    public TradingSessionOverrideService(InstrumentSessionMapper sessionMapper,
                                         TradingSessionOverrideMapper overrideMapper) {
        this.sessionMapper = sessionMapper;
        this.overrideMapper = overrideMapper;
    }

    public List<Map<String, Object>> effective(String instrumentId, LocalDate date) {
        List<Map<String, Object>> base = sessionMapper.findSessions(instrumentId);
        if (base.isEmpty()) {
            base = defaults();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> session : base) {
            String type = String.valueOf(session.get("session_type"));
            Map<String, Object> override = overrideMapper.find(instrumentId, date, type);
            if (override != null) {
                if (!Boolean.TRUE.equals(override.get("enabled"))) continue;
                Map<String, Object> adjusted = new LinkedHashMap<>(session);
                if (override.get("start_time") != null) {
                    adjusted.put("start_time", override.get("start_time"));
                }
                if (override.get("end_time") != null) {
                    adjusted.put("end_time", override.get("end_time"));
                }
                adjusted.put("override", true);
                adjusted.put("reason", override.get("reason"));
                out.add(adjusted);
            } else {
                out.add(session);
            }
        }
        return out;
    }

    public boolean allowed(String instrumentId, LocalDate sessionDate, String sessionType) {
        Map<String, Object> override = overrideMapper.find(instrumentId, sessionDate, sessionType);
        return override == null || Boolean.TRUE.equals(override.get("enabled"));
    }

    private static List<Map<String, Object>> defaults() {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(Map.of("session_type", "DAY", "start_time", "09:00", "end_time", "15:00"));
        out.add(Map.of("session_type", "NIGHT", "start_time", "21:00", "end_time", "02:30"));
        return out;
    }
}
