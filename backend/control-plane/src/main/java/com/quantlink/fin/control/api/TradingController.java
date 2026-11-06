package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class TradingController {
    public record DeploymentRequest(String strategyId, String version, String target, String mode) {
    }

    public record ManualOrderRequest(
        String accountId,
        String instrumentId,
        String side,
        double price,
        int qty
    ) {
    }

    private final JdbcTemplate jdbc;

    public TradingController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/deployments")
    public List<Map<String, Object>> deployments() {
        return jdbc.queryForList("""
            SELECT id, strategy_id, version, target, mode, status, created_at
            FROM deployments ORDER BY id DESC LIMIT 100
            """);
    }

    @PostMapping("/deployments")
    public Map<String, Object> deploy(@RequestBody DeploymentRequest request, Principal principal) {
        String mode = request.mode() == null || request.mode().isBlank() ? "SHADOW" : request.mode();
        String status = "ACTIVE".equalsIgnoreCase(mode) ? "ACTIVE" : "SHADOW";
        Long id = jdbc.queryForObject("""
            INSERT INTO deployments (strategy_id, version, target, mode, status)
            VALUES (?, ?, ?, ?, ?) RETURNING id
            """, Long.class, request.strategyId(), request.version(), request.target(), mode, status);
        audit(principal, "DEPLOY", request.strategyId(), Map.of("deploymentId", id, "mode", mode));
        return Map.of("id", id, "status", status, "strategyId", request.strategyId());
    }

    @PostMapping("/manual/orders")
    public Map<String, Object> manualOrder(@RequestBody ManualOrderRequest request, Principal principal) {
        if (request.qty() <= 0 || request.price() <= 0) {
            throw new IllegalArgumentException("price/qty must be positive");
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        if (!side.equals("B") && !side.equals("S")) {
            throw new IllegalArgumentException("side must be B or S");
        }
        Long nextId = jdbc.queryForObject(
            "SELECT COALESCE(MAX(client_order_id), 900000000) + 1 FROM orders", Long.class);
        jdbc.update("""
            INSERT INTO orders (client_order_id, account_id, instrument_id, side, offset_flag,
                                price, qty, filled_qty, status, source)
            VALUES (?, ?, ?, ?, 'OPEN', ?, ?, 0, 'NEW', 'manual')
            """, nextId, request.accountId(), request.instrumentId(), side, request.price(), request.qty());
        audit(principal, "MANUAL_ORDER", request.instrumentId(),
            Map.of("clientOrderId", nextId, "side", side, "price", request.price(), "qty", request.qty()));
        return Map.of("clientOrderId", nextId, "status", "NEW", "source", "manual");
    }

    private void audit(Principal principal, String action, String target, Map<String, Object> payload) {
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, ?, ?, ?::jsonb)
            """, principal == null ? "anonymous" : principal.getName(), action, target,
            toJson(payload));
    }

    private static String toJson(Map<String, Object> payload) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(entry.getKey()).append("\":");
            Object value = entry.getValue();
            if (value instanceof Number || value instanceof Boolean) {
                sb.append(value);
            } else {
                sb.append('"').append(String.valueOf(value).replace("\"", "\\\"")).append('"');
            }
        }
        return sb.append('}').toString();
    }
}
