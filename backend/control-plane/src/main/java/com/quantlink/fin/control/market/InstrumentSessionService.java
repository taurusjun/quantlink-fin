package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Resolves day/night trading sessions and the intraday phases within them. */
@Service
public class InstrumentSessionService {
    public record Phase(String type, String label, LocalTime start, LocalTime end,
                        boolean tradable) {
    }

    private static final LocalTime MORNING_END = LocalTime.of(10, 15);
    private static final LocalTime BREAK_END = LocalTime.of(10, 30);
    private static final LocalTime NOON_END = LocalTime.of(11, 30);
    private static final LocalTime AFTERNOON_START = LocalTime.of(13, 30);
    private static final LocalTime DAY_END = LocalTime.of(15, 0);
    private static final LocalTime NIGHT_AUCTION_START = LocalTime.of(20, 55);
    private static final LocalTime NIGHT_START = LocalTime.of(21, 0);

    private final InstrumentSessionMapper mapper;

    public InstrumentSessionService(InstrumentSessionMapper mapper) {
        this.mapper = mapper;
    }

    public List<Map<String, Object>> sessions(String instrumentId) {
        List<Map<String, Object>> rows = mapper.findSessions(instrumentId);
        if (!rows.isEmpty()) {
            return rows;
        }
        return defaults(exchangeOf(instrumentId));
    }

    /**
     * Intraday phases in the order a trader sees them. DAY/NIGHT outer windows
     * remain editable; the intraday auction/break/lunch structure is canonical.
     */
    /**
     * The exchange a contract trades on.
     *
     * <p>A contract can be quoted before the instrument master lists it — the
     * option panel subscribes whatever the quote cache holds. Falling back to
     * another contract of the same product keeps the session clock correct for
     * such a contract; without it the contract would look like it has no night
     * session and every night would be reported as closed.</p>
     */
    private String exchangeOf(String instrumentId) {
        String exchange = mapper.findExchange(instrumentId);
        if (exchange != null) return exchange;
        String product = productOf(instrumentId);
        return product == null ? null : mapper.findExchangeByProduct(product);
    }

    /** The product code of an instrument id: the letters before the month. */
    static String productOf(String instrumentId) {
        if (instrumentId == null) return null;
        int end = 0;
        while (end < instrumentId.length() && Character.isLetter(instrumentId.charAt(end))) end++;
        return end == 0 ? null : instrumentId.substring(0, end).toLowerCase(Locale.ROOT);
    }

    public List<Phase> phases(String instrumentId) {
        String exchange = exchangeOf(instrumentId);
        List<Phase> out = new ArrayList<>();
        for (Map<String, Object> row : sessions(instrumentId)) {
            String type = String.valueOf(row.get("session_type"));
            LocalTime start = parse(row.get("start_time"));
            LocalTime end = parse(row.get("end_time"));
            if (start == null || end == null) continue;
            if ("DAY".equals(type)) {
                boolean cffex = "CFFEX".equalsIgnoreCase(exchange);
                LocalTime auctionStart = start.minusMinutes(5);
                out.add(new Phase("DAY_AUCTION", "日盘集合竞价", auctionStart, start, true));
                if (cffex) {
                    out.add(new Phase("DAY_AM", "上午连续", start, NOON_END, true));
                    out.add(new Phase("DAY_PM", "下午连续", LocalTime.of(13, 0), end, true));
                } else {
                    out.add(new Phase("DAY_AM", "上午连续", start, MORNING_END, true));
                    out.add(new Phase("DAY_BREAK", "上午休息", MORNING_END, BREAK_END, false));
                    out.add(new Phase("DAY_LATE_AM", "上午连续", BREAK_END, NOON_END, true));
                    out.add(new Phase("DAY_PM", "下午连续", AFTERNOON_START, end, true));
                }
            } else if ("NIGHT".equals(type)) {
                out.add(new Phase("NIGHT_AUCTION", "夜盘集合竞价",
                    NIGHT_AUCTION_START, NIGHT_START, true));
                out.add(new Phase("NIGHT", "夜盘连续", NIGHT_START, end, true));
            }
        }
        return out;
    }

    public boolean tradableNow(String instrumentId, LocalTime now) {
        for (Phase phase : phases(instrumentId)) {
            if (!phase.tradable()) continue;
            if (within(now, phase.start(), phase.end())) return true;
        }
        return false;
    }

    private static boolean within(LocalTime now, LocalTime start, LocalTime end) {
        if (end.isAfter(start)) {
            return !now.isBefore(start) && now.isBefore(end);
        }
        return !now.isBefore(start) || now.isBefore(end);
    }

    private List<Map<String, Object>> defaults(String exchange) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(session("DAY",
            "CFFEX".equals(exchange) ? "09:30" : "09:00", "15:00"));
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

    private static LocalTime parse(Object value) {
        if (value == null) return null;
        try {
            return LocalTime.parse(String.valueOf(value));
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
