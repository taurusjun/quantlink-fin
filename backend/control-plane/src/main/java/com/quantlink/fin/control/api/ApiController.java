package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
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

    @GetMapping("/me")
    public Map<String, Object> me(Principal principal) {
        if (principal == null) {
            return Map.of("username", "anonymous", "role", "VIEWER", "canTrade", false);
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT username, role FROM users WHERE username = ? AND active = TRUE
            """, principal.getName());
        if (rows.isEmpty()) {
            return Map.of("username", principal.getName(), "role", "VIEWER", "canTrade", false);
        }
        String role = String.valueOf(rows.get(0).get("role")).replace("ROLE_", "").toUpperCase();
        boolean canTrade = "ADMIN".equals(role) || "TRADER".equals(role);
        return Map.of("username", principal.getName(), "role", role, "canTrade", canTrade);
    }

    public record PreferencesRequest(String preferredOrsId, String preferredAccountId) {
    }

    @GetMapping("/me/preferences")
    public Map<String, Object> preferences(Principal principal) {
        if (principal == null) return Map.of("preferredOrsId", "");
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT preferred_ors_id, preferred_account_id FROM users WHERE username = ?
            """, principal.getName());
        String preferred = rows.isEmpty() || rows.get(0).get("preferred_ors_id") == null
            ? "" : String.valueOf(rows.get(0).get("preferred_ors_id"));
        String account = rows.isEmpty() || rows.get(0).get("preferred_account_id") == null
            ? "" : String.valueOf(rows.get(0).get("preferred_account_id"));
        return Map.of("preferredOrsId", preferred, "preferredAccountId", account);
    }

    @PutMapping("/me/preferences")
    public Map<String, Object> updatePreferences(@RequestBody PreferencesRequest request, Principal principal) {
        if (principal != null) {
            jdbc.update("UPDATE users SET preferred_ors_id = ?, preferred_account_id = ? WHERE username = ?",
                request.preferredOrsId(), request.preferredAccountId(), principal.getName());
        }
        return Map.of("preferredOrsId", request.preferredOrsId() == null ? "" : request.preferredOrsId(),
            "preferredAccountId", request.preferredAccountId() == null ? "" : request.preferredAccountId());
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
        return jdbc.queryForList("SELECT id, name, broker, balance, available, margin, active FROM accounts WHERE account_type = 'TRADING' ORDER BY id");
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
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(defaultValue = "ALL") String status,
                                          @RequestParam(required = false) Long startMs,
                                          @RequestParam(required = false) Long endMs,
                                          @RequestParam(required = false) String accountId) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(1, page);
        String normalized = status == null ? "ALL" : status.toUpperCase();

        List<String> timeConditions = new ArrayList<>();
        List<Object> timeArgs = new ArrayList<>();
        addTimeRange(timeConditions, timeArgs, startMs, endMs);
        if (accountId != null && !accountId.isBlank()) {
            timeConditions.add("account_id = ?");
            timeArgs.add(accountId);
        }
        String timeWhere = timeConditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", timeConditions);

        Map<String, Object> counts = jdbc.queryForMap("""
            SELECT count(*) AS total,
                   count(*) FILTER (WHERE status IN ('OPEN', 'NEW', 'PARTIAL', 'ACK_TIMEOUT', 'CANCEL_REQUESTED', 'CANCEL_FAILED')) AS open,
                   count(*) FILTER (WHERE status = 'FILLED') AS filled,
                   count(*) FILTER (WHERE status = 'CANCELED') AS canceled
            FROM orders
            """ + timeWhere, timeArgs.toArray());

        List<String> conditions = new ArrayList<>();
        switch (normalized) {
            case "OPEN" -> conditions.add("status IN ('OPEN', 'NEW', 'PARTIAL', 'ACK_TIMEOUT', 'CANCEL_REQUESTED', 'CANCEL_FAILED')");
            case "FILLED" -> conditions.add("status = 'FILLED'");
            case "CANCELED" -> conditions.add("status = 'CANCELED'");
            case "REJECTED" -> conditions.add("status = 'REJECTED'");
            default -> { }
        }
        conditions.addAll(timeConditions);
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);

        List<Object> args = new ArrayList<>(timeArgs);
        long total = jdbc.queryForObject("SELECT count(*) FROM orders" + where, Long.class, args.toArray());

        args.add(safeSize);
        args.add((safePage - 1) * safeSize);
        List<Map<String, Object>> items = jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id, side, offset_flag, price, qty,
                   filled_qty, status, source, venue,
                   to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM orders
            """ + where + " ORDER BY created_at DESC, client_order_id DESC LIMIT ? OFFSET ?",
            args.toArray());
        return Map.of("items", items, "total", total, "page", safePage,
            "size", safeSize, "status", normalized, "counts", counts);
    }

    @GetMapping("/trades/page")
    public Map<String, Object> tradesPage(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(required = false) Long startMs,
                                          @RequestParam(required = false) Long endMs) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(1, page);
        List<String> conditions = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        addTimeRange(conditions, args, startMs, endMs);
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        long total = jdbc.queryForObject("SELECT count(*) FROM trades" + where, Long.class, args.toArray());
        args.add(safeSize);
        args.add((safePage - 1) * safeSize);
        List<Map<String, Object>> items = jdbc.queryForList("""
            SELECT btrim(trade_id) AS trade_id, client_order_id, instrument_id, side, price, qty, fee,
                   to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS') AS created_at
            FROM trades
            """ + where + " ORDER BY created_at DESC, trade_id DESC LIMIT ? OFFSET ?",
            args.toArray());
        return Map.of("items", items, "total", total, "page", safePage, "size", safeSize);
    }

    private static void addTimeRange(List<String> conditions, List<Object> args,
                                     Long startMs, Long endMs) {
        if (startMs != null) {
            conditions.add("created_at >= ?");
            args.add(new Timestamp(startMs));
        }
        if (endMs != null) {
            conditions.add("created_at <= ?");
            args.add(new Timestamp(endMs));
        }
    }

    @GetMapping("/strategies")
    public List<Map<String, Object>> strategies() {
        return jdbc.queryForList("""
            SELECT s.id, s.name, s.strategy_type, s.status, s.version,
                   s.config_json::text AS config_json,
                   s.config_json->>'underlying' AS target,
                   COALESCE(d.status, 'UNDEPLOYED') AS deployment_status,
                   d.deployment_id, d.target_ors_id, d.actual_state,
                   d.mode AS last_mode,
                   s.created_at
            FROM strategies s
            LEFT JOIN LATERAL (
                SELECT deployment_id, status, target_ors_id, actual_state,
                       desired_state AS mode
                FROM strategy_deployments
                WHERE strategy_id = s.id
                ORDER BY deployment_id DESC LIMIT 1
            ) d ON TRUE
            ORDER BY s.id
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
