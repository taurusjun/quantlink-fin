package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.BookPositionMapper;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/** Attribution ledger for MANUAL and UNASSIGNED books. */
@Service
public class BookPositionService {
    private final BookPositionMapper mapper;

    public BookPositionService(BookPositionMapper mapper) {
        this.mapper = mapper;
    }

    public void applyFill(String bookId, String bookType, String accountId,
                          String counterpartyId, String exchange, String instrumentId,
                          String side, String offset, int qty, double price) {
        if (bookId == null || bookId.isBlank() || "STRATEGY".equalsIgnoreCase(bookType)) return;
        Map<String, Object> current = mapper.find(bookId, accountId, exchange, instrumentId);
        int todayLong = intValue(current, "today_long");
        int todayShort = intValue(current, "today_short");
        int yesterdayLong = intValue(current, "yesterday_long");
        int yesterdayShort = intValue(current, "yesterday_short");
        int oldLong = intValue(current, "long_qty");
        int oldShort = intValue(current, "short_qty");
        double avg = number(current, "avg_price");
        if ("B".equalsIgnoreCase(side)) {
            if ("OPEN".equalsIgnoreCase(offset)) {
                avg = weightedAverage(avg, oldLong, price, qty);
                todayLong += qty;
            } else if ("CLOSE_TODAY".equalsIgnoreCase(offset)) {
                if (qty > todayShort) throw new IllegalStateException("book close exceeds today short");
                todayShort -= qty;
            } else if ("CLOSE_YESTERDAY".equalsIgnoreCase(offset)) {
                if (qty > yesterdayShort) throw new IllegalStateException("book close exceeds yesterday short");
                yesterdayShort -= qty;
            } else {
                int closeToday = Math.min(qty, todayShort);
                if (qty - closeToday > yesterdayShort) {
                    throw new IllegalStateException("book close exceeds short position");
                }
                todayShort -= closeToday;
                yesterdayShort -= qty - closeToday;
            }
        } else {
            if ("OPEN".equalsIgnoreCase(offset)) {
                avg = weightedAverage(avg, oldShort, price, qty);
                todayShort += qty;
            } else if ("CLOSE_TODAY".equalsIgnoreCase(offset)) {
                if (qty > todayLong) throw new IllegalStateException("book close exceeds today long");
                todayLong -= qty;
            } else if ("CLOSE_YESTERDAY".equalsIgnoreCase(offset)) {
                if (qty > yesterdayLong) throw new IllegalStateException("book close exceeds yesterday long");
                yesterdayLong -= qty;
            } else {
                int closeToday = Math.min(qty, todayLong);
                if (qty - closeToday > yesterdayLong) {
                    throw new IllegalStateException("book close exceeds long position");
                }
                todayLong -= closeToday;
                yesterdayLong -= qty - closeToday;
            }
        }
        int longQty = todayLong + yesterdayLong;
        int shortQty = todayShort + yesterdayShort;
        if (longQty == 0 && shortQty == 0) avg = 0;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("bookId", bookId);
        row.put("bookType", bookType == null ? "MANUAL" : bookType);
        row.put("accountId", accountId);
        row.put("counterpartyId", counterpartyId);
        row.put("exchange", exchange);
        row.put("instrumentId", instrumentId);
        row.put("todayLong", todayLong);
        row.put("todayShort", todayShort);
        row.put("yesterdayLong", yesterdayLong);
        row.put("yesterdayShort", yesterdayShort);
        row.put("longQty", longQty);
        row.put("shortQty", shortQty);
        row.put("avgPrice", avg);
        row.put("realizedPnl", number(current, "realized_pnl"));
        row.put("fees", number(current, "fees"));
        mapper.upsert(row);
    }

    private static double weightedAverage(double oldAvg, int oldQty, double price, int qty) {
        if (oldQty <= 0 || oldAvg <= 0) return price;
        return (oldAvg * oldQty + price * qty) / (oldQty + qty);
    }

    private static int intValue(Map<String, Object> row, String key) {
        if (row == null) return 0;
        Object value = row.get(key);
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double number(Map<String, Object> row, String key) {
        if (row == null) return 0;
        Object value = row.get(key);
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
