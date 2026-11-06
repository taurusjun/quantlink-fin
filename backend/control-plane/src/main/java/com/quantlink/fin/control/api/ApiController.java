package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ApiController {
    private final JdbcTemplate jdbc;

    public ApiController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP",
            "service", "quantlink-fin-control-plane",
            "time", Instant.now().toString()
        );
    }

    @GetMapping("/instruments")
    public List<Map<String, Object>> instruments() {
        return jdbc.queryForList("""
            SELECT id, exchange, product, instrument_type, underlying_id, expiry, strike, call_put,
                   multiplier, tick_size, lot_size, active
            FROM instruments ORDER BY id
            """);
    }

    @GetMapping("/accounts")
    public List<Map<String, Object>> accounts() {
        return jdbc.queryForList("SELECT id, name, broker, balance, available, margin, active FROM accounts ORDER BY id");
    }

    @GetMapping("/positions")
    public List<Map<String, Object>> positions() {
        return jdbc.queryForList("""
            SELECT p.account_id, p.instrument_id, p.long_qty, p.short_qty, p.avg_price, p.updated_at
            FROM positions p ORDER BY p.account_id, p.instrument_id
            """);
    }

    @GetMapping("/orders")
    public List<Map<String, Object>> orders() {
        return jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id, side, offset_flag, price, qty,
                   filled_qty, status, source, venue, created_at
            FROM orders ORDER BY client_order_id
            """);
    }


    @GetMapping("/orders/page")
    public Map<String, Object> ordersPage(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(1, page);
        long total = jdbc.queryForObject("SELECT count(*) FROM orders", Long.class);
        List<Map<String, Object>> items = jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id, side, offset_flag, price, qty,
                   filled_qty, status, source, venue,
                   to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM orders
            ORDER BY created_at DESC, client_order_id DESC
            LIMIT ? OFFSET ?
            """, safeSize, (safePage - 1) * safeSize);
        return Map.of("items", items, "total", total, "page", safePage, "size", safeSize);
    }

    @GetMapping("/trades/page")
    public Map<String, Object> tradesPage(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(1, page);
        long total = jdbc.queryForObject("SELECT count(*) FROM trades", Long.class);
        List<Map<String, Object>> items = jdbc.queryForList("""
            SELECT btrim(trade_id) AS trade_id, client_order_id, instrument_id, side, price, qty, fee,
                   to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM trades
            ORDER BY created_at DESC, trade_id DESC
            LIMIT ? OFFSET ?
            """, safeSize, (safePage - 1) * safeSize);
        return Map.of("items", items, "total", total, "page", safePage, "size", safeSize);
    }

    @GetMapping("/strategies")
    public List<Map<String, Object>> strategies() {
        return jdbc.queryForList("""
            SELECT id, name, strategy_type, status, version, config_json, created_at
            FROM strategies ORDER BY id
            """);
    }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit() {
        return jdbc.queryForList("""
            SELECT actor, action, target, payload_json::text AS payload_json, created_at
            FROM audit_log ORDER BY id DESC LIMIT 100
            """);
    }
}
