package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Strategy-owned position ledger used by closeout, PnL and emergency flatten. */
@Service
public class StrategyPositionService {
    private final StrategyPositionMapper mapper;

    public StrategyPositionService(StrategyPositionMapper mapper) {
        this.mapper = mapper;
    }

    public List<Map<String, Object>> list(String strategyId) {
        return mapper.listByStrategy(strategyId);
    }

    public void applyFill(String strategyId, String accountId, String instrumentId,
                          String side, String offset, int qty, double price) {
        applyFill(strategyId, accountId, instrumentId, side, offset, qty, price, 0);
    }

    /**
     * Apply an attributed fill and keep realized PnL/fees in the same
     * transaction as the position mutation. The close price is matched
     * against the strategy's own average, not the account's average.
     */
    public void applyFill(String strategyId, String accountId, String instrumentId,
                          String side, String offset, int qty, double price, double fee) {
        mapper.ensureStrategyBook(strategyId);
        Map<String, Object> context = mapper.findContext(strategyId, accountId, instrumentId);
        String exchange = context == null ? "SIM" : String.valueOf(context.get("exchange"));
        long positionEpoch = context == null ? 0 : longValue(context, "position_epoch");
        Map<String, Object> current = mapper.findForUpdate(strategyId, accountId, exchange,
            instrumentId, positionEpoch);
        if (!"OPEN".equalsIgnoreCase(offset) && qty > 0) {
            int available = closeable(strategyId, accountId, instrumentId, side, offset);
            if (qty > available) {
                throw new IllegalStateException("strategy close exceeds attributed position: "
                    + "requested=" + qty + " available=" + available);
            }
        }
        int todayLong = intValue(current, "today_long");
        int todayShort = intValue(current, "today_short");
        int yesterdayLong = intValue(current, "yesterday_long");
        int yesterdayShort = intValue(current, "yesterday_short");
        double avg = number(current, "avg_price");
        int oldLong = intValue(current, "long_qty");
        int oldShort = intValue(current, "short_qty");
        double multiplier = context == null ? 1 : number(context, "multiplier");
        if (multiplier <= 0) multiplier = 1;
        double realized = 0;
        if (!"OPEN".equalsIgnoreCase(offset) && avg > 0 && qty > 0) {
            realized = "B".equalsIgnoreCase(side)
                ? (avg - price) * qty * multiplier
                : (price - avg) * qty * multiplier;
        }

        if ("B".equalsIgnoreCase(side)) {
            if ("OPEN".equals(offset)) {
                avg = weightedAverage(avg, oldLong, price, qty);
                todayLong += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayShort = Math.max(0, todayShort - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayShort = Math.max(0, yesterdayShort - qty);
            } else {
                int closeToday = Math.min(qty, todayShort);
                todayShort -= closeToday;
                yesterdayShort = Math.max(0, yesterdayShort - (qty - closeToday));
            }
        } else {
            if ("OPEN".equals(offset)) {
                avg = weightedAverage(avg, oldShort, price, qty);
                todayShort += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayLong = Math.max(0, todayLong - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayLong = Math.max(0, yesterdayLong - qty);
            } else {
                int closeToday = Math.min(qty, todayLong);
                todayLong -= closeToday;
                yesterdayLong = Math.max(0, yesterdayLong - (qty - closeToday));
            }
        }

        int longQty = todayLong + yesterdayLong;
        int shortQty = todayShort + yesterdayShort;
        if (longQty == 0 && shortQty == 0) avg = 0;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("strategyId", strategyId);
        row.put("bookId", context == null ? null : context.get("book_id"));
        row.put("positionEpoch", positionEpoch);
        row.put("accountId", accountId);
        row.put("counterpartyId", context == null ? null : context.get("counterparty_id"));
        row.put("exchange", exchange);
        row.put("instrumentId", instrumentId);
        row.put("source", "LEDGER");
        row.put("stale", false);
        row.put("realizedPnl", number(current, "realized_pnl") + realized);
        row.put("fees", number(current, "fees") + fee);
        row.put("todayLong", todayLong);
        row.put("todayShort", todayShort);
        row.put("yesterdayLong", yesterdayLong);
        row.put("yesterdayShort", yesterdayShort);
        row.put("longQty", longQty);
        row.put("shortQty", shortQty);
        row.put("avgPrice", avg);
        mapper.upsert(row);
    }

    /**
     * Closeable quantity is the stricter of the strategy ledger and the
     * counter-authoritative account position. Callers must reject when the
     * requested quantity exceeds this value; this method never clamps.
     */
    public int closeable(String strategyId, String accountId, String instrumentId,
                         String side, String offset) {
        Map<String, Object> context = mapper.findContext(strategyId, accountId, instrumentId);
        String exchange = context == null ? "SIM" : String.valueOf(context.get("exchange"));
        long epoch = context == null ? 0 : longValue(context, "position_epoch");
        Map<String, Object> strategy = mapper.find(strategyId, accountId, exchange,
            instrumentId, epoch);
        Map<String, Object> account = mapper.findAccountPosition(accountId, instrumentId);
        return Math.min(closeable(strategy, side, offset), closeable(account, side, offset));
    }

    private static int closeable(Map<String, Object> row, String side, String offset) {
        boolean sell = "S".equalsIgnoreCase(side);
        int today = intValue(row, sell ? "today_long" : "today_short");
        int yesterday = intValue(row, sell ? "yesterday_long" : "yesterday_short");
        int total = intValue(row, sell ? "long_qty" : "short_qty");
        if (total <= 0) total = today + yesterday;
        if ("CLOSE_TODAY".equalsIgnoreCase(offset)) return Math.max(0, today);
        if ("CLOSE_YESTERDAY".equalsIgnoreCase(offset)) return Math.max(0, yesterday);
        return Math.max(0, total);
    }

    private static long longValue(Map<String, Object> row, String key) {
        if (row == null) return 0;
        Object value = row.get(key);
        return value instanceof Number number ? number.longValue() : 0;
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
