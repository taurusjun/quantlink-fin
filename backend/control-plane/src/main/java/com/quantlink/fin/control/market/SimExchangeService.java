package com.quantlink.fin.control.market;

import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class SimExchangeService {
    public record FillView(double price, int qty, String side) {
    }

    public record Result(
        boolean enabled,
        String status,
        int filledQty,
        int remainingQty,
        double avgPrice,
        java.util.List<FillView> fills
    ) {
    }

    private final boolean enabled;
    private final JdbcTemplate jdbc;
    private final Map<String, SimExchange> exchanges = new ConcurrentHashMap<>();

    public SimExchangeService(@Value("${qf.sim.enabled:true}") boolean enabled, JdbcTemplate jdbc) {
        this.enabled = enabled;
        this.jdbc = jdbc;
    }

    public void onTick(MarketDataService.Tick tick) {
        double bid = tick.bidPrice() > 0 ? tick.bidPrice() : tick.lastPrice();
        double ask = tick.askPrice() > 0 ? tick.askPrice() : tick.lastPrice();
        SimMarketData data = new SimMarketData(
            tick.instrumentId(),
            new double[]{bid, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.bidQty()), 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.askQty()), 0, 0, 0, 0}
        );
        for (SimExchange exchange : exchanges.values()) {
            for (SimExchange.SimResult result : exchange.updateMarketData(data)) {
                applyRestingResult(result);
            }
        }
    }

    private SimExchange exchange(String accountId) {
        String key = accountId == null || accountId.isBlank() ? "SIMLOCAL-001" : accountId;
        return exchanges.computeIfAbsent(key, ignored -> new SimExchange(1_000_000, 0.0001));
    }

    private void applyRestingResult(SimExchange.SimResult result) {
        if (!enabled || result.fills().isEmpty()) {
            return;
        }
        long clientOrderId = result.update().clientOrderId();
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT account_id, instrument_id, side, offset_flag
            FROM orders WHERE client_order_id = ?
            """, clientOrderId);
        if (rows.isEmpty()) {
            return;
        }
        String accountId = String.valueOf(rows.get(0).get("account_id"));
        String instrumentId = String.valueOf(rows.get(0).get("instrument_id"));
        String side = String.valueOf(rows.get(0).get("side"));
        String offset = String.valueOf(rows.get(0).get("offset_flag"));
        jdbc.update("""
            UPDATE orders SET status = ?, filled_qty = filled_qty + ?
            WHERE client_order_id = ?
            """, result.update().status().name(), result.update().filledQty(), clientOrderId);
        int index = 0;
        for (SimFill fill : result.fills()) {
            jdbc.update("""
                INSERT INTO trades (trade_id, client_order_id, instrument_id, side, price, qty, fee)
                VALUES (?, ?, ?, ?, ?, ?, 0)
                ON CONFLICT (trade_id) DO NOTHING
                """, "SIM-" + clientOrderId + "-T" + (++index) + "-" + System.nanoTime(),
                clientOrderId, instrumentId, fill.side() == SimSide.BUY ? "B" : "S",
                fill.price(), fill.qty());
            applyPosition(accountId, instrumentId, side, offset, fill.qty());
        }
    }

    private void applyPosition(String accountId, String instrumentId, String side,
                               String offset, int qty) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT COALESCE(today_long, 0) AS today_long, COALESCE(today_short, 0) AS today_short,
                   COALESCE(yesterday_long, 0) AS yesterday_long,
                   COALESCE(yesterday_short, 0) AS yesterday_short
            FROM positions WHERE account_id = ? AND instrument_id = ?
            """, accountId, instrumentId);
        int todayLong = rows.isEmpty() ? 0 : ((Number) rows.get(0).get("today_long")).intValue();
        int todayShort = rows.isEmpty() ? 0 : ((Number) rows.get(0).get("today_short")).intValue();
        int yesterdayLong = rows.isEmpty() ? 0 : ((Number) rows.get(0).get("yesterday_long")).intValue();
        int yesterdayShort = rows.isEmpty() ? 0 : ((Number) rows.get(0).get("yesterday_short")).intValue();
        int remaining = qty;
        if ("B".equals(side)) {
            if ("OPEN".equals(offset)) {
                todayLong += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayShort = Math.max(0, todayShort - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayShort = Math.max(0, yesterdayShort - qty);
            } else {
                int closeToday = Math.min(remaining, todayShort);
                todayShort -= closeToday;
                remaining -= closeToday;
                yesterdayShort = Math.max(0, yesterdayShort - remaining);
            }
        } else {
            if ("OPEN".equals(offset)) {
                todayShort += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayLong = Math.max(0, todayLong - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayLong = Math.max(0, yesterdayLong - qty);
            } else {
                int closeToday = Math.min(remaining, todayLong);
                todayLong -= closeToday;
                remaining -= closeToday;
                yesterdayLong = Math.max(0, yesterdayLong - remaining);
            }
        }
        int longQty = todayLong + yesterdayLong;
        int shortQty = todayShort + yesterdayShort;
        double avg = exchange(accountId).position(instrumentId).avgPrice();
        jdbc.update("""
            INSERT INTO positions (account_id, instrument_id, long_qty, short_qty,
                                   today_long, today_short, yesterday_long, yesterday_short,
                                   avg_price, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                long_qty = EXCLUDED.long_qty, short_qty = EXCLUDED.short_qty,
                today_long = EXCLUDED.today_long, today_short = EXCLUDED.today_short,
                yesterday_long = EXCLUDED.yesterday_long, yesterday_short = EXCLUDED.yesterday_short,
                avg_price = EXCLUDED.avg_price, updated_at = now()
            """, accountId, instrumentId, longQty, shortQty,
            todayLong, todayShort, yesterdayLong, yesterdayShort, avg);
    }

    public void applyFillPosition(String accountId, String instrumentId, String side,
                                  String offset, int qty) {
        applyPosition(accountId, instrumentId, side, offset, qty);
    }

    public Result submit(String accountId, String instrumentId, String side, double price, int qty) {
        if (!enabled) {
            return new Result(false, "DISABLED", 0, qty, 0, java.util.List.of());
        }
        SimExchange.SimResult result = exchange(accountId).submitOrder(new SimOrderRequest(
            0, instrumentId,
            "B".equalsIgnoreCase(side) ? SimSide.BUY : SimSide.SELL,
            price, qty, false, SimTimeInForce.DAY
        ), System.nanoTime());
        return new Result(true, result.update().status().name(),
            result.update().filledQty(), result.update().remainingQty(), result.update().avgPrice(),
            result.fills().stream().map(f -> new FillView(f.price(), f.qty(),
                f.side() == SimSide.BUY ? "B" : "S")).toList());
    }

    public SimOrderUpdate cancel(String accountId, long clientOrderId) {
        return exchange(accountId).cancel(clientOrderId);
    }

    public SimExchange.SimPosition position(String accountId, String instrumentId) {
        return exchange(accountId).position(instrumentId);
    }

    public SimExchange.SimAccount account(String accountId) {
        return exchange(accountId).account();
    }

    public boolean enabled() {
        return enabled;
    }
}
