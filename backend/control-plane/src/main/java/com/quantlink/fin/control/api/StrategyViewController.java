package com.quantlink.fin.control.api;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strategy-centric read model. Orders carry strategy_id, so a strategy view can
 * show its own indicators, orders, fills and net positions without inventing
 * attribution at read time.
 */
@RestController
@RequestMapping("/api/v1/strategies")
public class StrategyViewController {
    private final JdbcTemplate jdbc;

    public StrategyViewController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/{id}/view")
    public Map<String, Object> view(@PathVariable String id,
                                    @RequestParam(defaultValue = "1") int orderPage,
                                    @RequestParam(defaultValue = "20") int orderSize,
                                    @RequestParam(defaultValue = "1") int tradePage,
                                    @RequestParam(defaultValue = "20") int tradeSize) {
        Map<String, Object> strategy;
        try {
            strategy = jdbc.queryForMap("""
                SELECT s.id, s.name, s.strategy_type, s.status, s.version,
                       s.config_json::text AS config_json,
                       s.config_json->>'underlying' AS target,
                       COALESCE(d.status, 'UNDEPLOYED') AS deployment_status,
                       d.deployment_id, d.target_ors_id,
                       s.created_at
                FROM strategies s
                LEFT JOIN LATERAL (
                    SELECT deployment_id, status, target_ors_id
                    FROM strategy_deployments
                    WHERE strategy_id = s.id
                    ORDER BY deployment_id DESC LIMIT 1
                ) d ON TRUE
                WHERE s.id = ?
                """, id);
        } catch (EmptyResultDataAccessException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }

        List<Map<String, Object>> indicators = jdbc.queryForList("""
            SELECT d.id, d.name, d.indicator_type, d.symbol, d.unit, d.color,
                   d.warning_threshold, d.critical_threshold,
                   v.value, v.status, v.message,
                   to_char(v.ts AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS value_ts
            FROM indicator_defs d
            LEFT JOIN LATERAL (
                SELECT value, status, message, ts
                FROM indicator_values
                WHERE indicator_id = d.id
                ORDER BY ts DESC LIMIT 1
            ) v ON TRUE
            WHERE d.strategy_id = ?
            ORDER BY d.id
            """, id);

        List<Map<String, Object>> orders = jdbc.queryForList("""
            SELECT client_order_id, instrument_id, side, price, qty, filled_qty, status, venue,
                   to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM orders
            WHERE strategy_id = ?
            ORDER BY created_at DESC, client_order_id DESC
            LIMIT ? OFFSET ?
            """, id, Math.max(1, Math.min(orderSize, 100)),
            (Math.max(1, orderPage) - 1) * Math.max(1, Math.min(orderSize, 100)));

        List<Map<String, Object>> trades = jdbc.queryForList("""
            SELECT btrim(t.trade_id) AS trade_id, t.client_order_id, t.instrument_id,
                   t.side, t.price, t.qty,
                   to_char(t.created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM trades t
            JOIN orders o ON o.client_order_id = t.client_order_id
            WHERE o.strategy_id = ?
            ORDER BY t.created_at DESC, t.trade_id DESC
            LIMIT ? OFFSET ?
            """, id, Math.max(1, Math.min(tradeSize, 100)),
            (Math.max(1, tradePage) - 1) * Math.max(1, Math.min(tradeSize, 100)));

        List<Map<String, Object>> shadowOrders = jdbc.queryForList("""
            SELECT id, instrument_id, side, price, qty, signal, status,
                   to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM shadow_orders
            WHERE strategy_id = ?
            ORDER BY id DESC
            LIMIT 20
            """, id);

        Map<String, Object> stats = stats(id, indicators.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("strategy", strategy);
        result.put("stats", stats);
        result.put("indicators", indicators);
        result.put("orders", orders);
        result.put("trades", trades);
        result.put("shadowOrders", shadowOrders);
        if ("futures_pair".equals(String.valueOf(strategy.get("strategy_type")))) {
            List<Map<String, Object>> pair = jdbc.queryForList("""
                SELECT strategy_id, ors_id, state_json::text AS state_json, updated_at
                FROM pair_state WHERE strategy_id = ?
                """, id);
            result.put("pair", pair.isEmpty()
                ? Map.of("strategyId", id, "stateJson", "{}", "updatedAt", "")
                : pair.get(0));
        }
        result.put("orderPage", Math.max(1, orderPage));
        result.put("orderSize", Math.max(1, Math.min(orderSize, 100)));
        result.put("tradePage", Math.max(1, tradePage));
        result.put("tradeSize", Math.max(1, Math.min(tradeSize, 100)));
        return result;
    }

    private Map<String, Object> stats(String strategyId, int indicatorCount) {
        List<Map<String, Object>> allTrades = jdbc.queryForList("""
            SELECT t.instrument_id, t.side, t.price, t.qty, t.fee, i.multiplier
            FROM trades t
            JOIN orders o ON o.client_order_id = t.client_order_id
            JOIN instruments i ON i.id = t.instrument_id
            WHERE o.strategy_id = ?
            ORDER BY t.created_at, t.trade_id
            """, strategyId);

        Map<String, PositionState> positions = new LinkedHashMap<>();
        double realized = 0;
        double fees = 0;
        for (Map<String, Object> trade : allTrades) {
            String instrument = String.valueOf(trade.get("instrument_id"));
            String side = String.valueOf(trade.get("side"));
            double price = ((Number) trade.get("price")).doubleValue();
            int qty = ((Number) trade.get("qty")).intValue();
            double multiplier = ((Number) trade.get("multiplier")).doubleValue();
            fees += trade.get("fee") == null ? 0 : ((Number) trade.get("fee")).doubleValue();
            PositionState state = positions.computeIfAbsent(instrument, ignored -> new PositionState());
            int remaining = qty;
            if ("B".equals(side)) {
                int close = (int) Math.min(remaining, state.shortQty);
                if (close > 0) {
                    realized += (state.shortAvg - price) * close * multiplier;
                    state.shortQty -= close;
                    remaining -= close;
                }
                if (remaining > 0) {
                    state.longAvg = state.longQty == 0 ? price
                        : (state.longAvg * state.longQty + price * remaining) / (state.longQty + remaining);
                    state.longQty += remaining;
                }
            } else {
                int close = (int) Math.min(remaining, state.longQty);
                if (close > 0) {
                    realized += (price - state.longAvg) * close * multiplier;
                    state.longQty -= close;
                    remaining -= close;
                }
                if (remaining > 0) {
                    state.shortAvg = state.shortQty == 0 ? price
                        : (state.shortAvg * state.shortQty + price * remaining) / (state.shortQty + remaining);
                    state.shortQty += remaining;
                }
            }
        }

        List<Map<String, Object>> netPositions = new ArrayList<>();
        for (Map.Entry<String, PositionState> entry : positions.entrySet()) {
            PositionState state = entry.getValue();
            double net = state.longQty - state.shortQty;
            if (Math.abs(net) < 0.000001) continue;
            netPositions.add(Map.of(
                "instrumentId", entry.getKey(),
                "netQty", net,
                "longQty", state.longQty,
                "shortQty", state.shortQty,
                "avgPrice", net > 0 ? state.longAvg : state.shortAvg
            ));
        }

        long orderCount = jdbc.queryForObject(
            "SELECT count(*) FROM orders WHERE strategy_id = ?", Long.class, strategyId);
        long filledOrders = jdbc.queryForObject(
            "SELECT count(*) FROM orders WHERE strategy_id = ? AND status = 'FILLED'",
            Long.class, strategyId);
        long tradeCount = jdbc.queryForObject("""
            SELECT count(*) FROM trades t JOIN orders o ON o.client_order_id = t.client_order_id
            WHERE o.strategy_id = ?
            """, Long.class, strategyId);
        long shadowCount = jdbc.queryForObject(
            "SELECT count(*) FROM shadow_orders WHERE strategy_id = ?", Long.class, strategyId);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("orderCount", orderCount);
        stats.put("filledOrderCount", filledOrders);
        stats.put("tradeCount", tradeCount);
        stats.put("shadowCount", shadowCount);
        stats.put("indicatorCount", indicatorCount);
        stats.put("realizedPnl", Math.round((realized - fees) * 100.0) / 100.0);
        stats.put("fees", Math.round(fees * 100.0) / 100.0);
        stats.put("netPositions", netPositions);
        return stats;
    }

    private static final class PositionState {
        double longQty;
        double longAvg;
        double shortQty;
        double shortAvg;
    }
}
