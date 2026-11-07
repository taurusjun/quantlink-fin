package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategies/{id}/common-config")
public class StrategyCommonConfigController {
    private final JdbcTemplate jdbc;

    public StrategyCommonConfigController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT strategy_id, size, max_size, bid_size, ask_size, bid_max_size,
                   ask_max_size, max_quote_level, supporting_orders, max_orders,
                   max_traded_qty, cross_value, slop_ticks, max_open_orders,
                   max_loss, upnl_loss, stop_loss,
                   to_char(closeout_time, 'HH24:MI') AS closeout_time,
                   to_char(aggressive_flat_time, 'HH24:MI') AS aggressive_flat_time,
                   advanced_json::text AS advanced_json, updated_at
            FROM strategy_common_configs WHERE strategy_id = ?
            """, id);
        if (rows.isEmpty()) {
            return CommonConfigDefaults.of(id);
        }
        return rows.get(0);
    }

    @PutMapping
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody Map<String, Object> body,
                                      Principal principal) {
        jdbc.update("""
            INSERT INTO strategy_common_configs
                (strategy_id, size, max_size, bid_size, ask_size, bid_max_size,
                 ask_max_size, max_quote_level, supporting_orders, max_orders,
                 max_traded_qty, cross_value, slop_ticks, max_open_orders,
                 max_loss, upnl_loss, stop_loss, closeout_time, aggressive_flat_time,
                 advanced_json, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::time, ?::time, ?::jsonb, now())
            ON CONFLICT (strategy_id) DO UPDATE SET
                size = EXCLUDED.size, max_size = EXCLUDED.max_size,
                bid_size = EXCLUDED.bid_size, ask_size = EXCLUDED.ask_size,
                bid_max_size = EXCLUDED.bid_max_size, ask_max_size = EXCLUDED.ask_max_size,
                max_quote_level = EXCLUDED.max_quote_level,
                supporting_orders = EXCLUDED.supporting_orders,
                max_orders = EXCLUDED.max_orders, max_traded_qty = EXCLUDED.max_traded_qty,
                cross_value = EXCLUDED.cross_value, slop_ticks = EXCLUDED.slop_ticks,
                max_open_orders = EXCLUDED.max_open_orders,
                max_loss = EXCLUDED.max_loss, upnl_loss = EXCLUDED.upnl_loss,
                stop_loss = EXCLUDED.stop_loss, closeout_time = EXCLUDED.closeout_time,
                aggressive_flat_time = EXCLUDED.aggressive_flat_time,
                advanced_json = EXCLUDED.advanced_json, updated_at = now()
            """, id, integer(body, "size", 1), integer(body, "maxSize", 16),
            integer(body, "bidSize", 4), integer(body, "askSize", 4),
            integer(body, "bidMaxSize", 32), integer(body, "askMaxSize", 32),
            integer(body, "maxQuoteLevel", 3), integer(body, "supportingOrders", 2),
            integer(body, "maxOrders", 2), integer(body, "maxTradedQty", 0),
            number(body, "crossValue", 3), number(body, "slopTicks", 0.5),
            integer(body, "maxOpenOrders", 2), number(body, "maxLoss", 0),
            number(body, "upnlLoss", 0), number(body, "stopLoss", 0),
            time(body, "closeoutTime"), time(body, "aggressiveFlatTime"),
            toJson(body.get("advanced")));
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, 'COMMON_CONFIG_UPDATE', ?, '{}'::jsonb)
            """, principal == null ? "system" : principal.getName(), id);
        return get(id);
    }

    private static int integer(Map<String, Object> body, String key, int fallback) {
        Object value = body.get(key);
        if (value instanceof Number n) return n.intValue();
        try {
            return value == null || String.valueOf(value).isBlank() ? fallback
                : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid " + key);
        }
    }

    private static double number(Map<String, Object> body, String key, double fallback) {
        Object value = body.get(key);
        if (value instanceof Number n) return n.doubleValue();
        try {
            return value == null || String.valueOf(value).isBlank() ? fallback
                : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid " + key);
        }
    }

    private static String time(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    private static String toJson(Object value) {
        if (!(value instanceof Map<?, ?> map) || map.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(entry.getKey()).append('"').append(':');
            Object item = entry.getValue();
            if (item == null) {
                sb.append("null");
            } else if (item instanceof Number || item instanceof Boolean) {
                sb.append(item);
            } else {
                sb.append('"').append(item).append('"');
            }
        }
        return sb.append('}').toString();
    }
}
