package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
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

    public record StrategyRequest(
        String name,
        String strategyType,
        String status,
        String version,
        String configJson
    ) {
    }

    public record StrategyStatusRequest(String status) {
    }

    private final JdbcTemplate jdbc;
    private final ManualOrderPublisher manualOrderPublisher;

    public TradingController(JdbcTemplate jdbc, ManualOrderPublisher manualOrderPublisher) {
        this.jdbc = jdbc;
        this.manualOrderPublisher = manualOrderPublisher;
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

    @GetMapping("/strategies/{id}")
    public Map<String, Object> strategy(@org.springframework.web.bind.annotation.PathVariable String id) {
        return jdbc.queryForMap("""
            SELECT id, name, strategy_type, status, version, config_json::text AS config_json, created_at
            FROM strategies WHERE id = ?
            """, id);
    }

    @PostMapping("/strategies")
    public Map<String, Object> createStrategy(@RequestBody StrategyRequest request, Principal principal) {
        jdbc.update("""
            INSERT INTO strategies (id, name, strategy_type, status, version, config_json)
            VALUES (?, ?, ?, ?, ?, ?::jsonb)
            """, request.name(), request.name(), request.strategyType(),
            request.status() == null ? "DRAFT" : request.status(),
            request.version() == null ? "v0.1.0" : request.version(),
            request.configJson() == null ? "{}" : request.configJson());
        audit(principal, "CREATE_STRATEGY", request.name(), Map.of("type", String.valueOf(request.strategyType())));
        return Map.of("id", request.name(), "status", request.status() == null ? "DRAFT" : request.status());
    }

    @org.springframework.web.bind.annotation.PutMapping("/strategies/{id}")
    public Map<String, Object> updateStrategy(@org.springframework.web.bind.annotation.PathVariable String id,
                                               @RequestBody StrategyRequest request, Principal principal) {
        int updated = jdbc.update("""
            UPDATE strategies
            SET name = COALESCE(?, name), strategy_type = COALESCE(?, strategy_type),
                status = COALESCE(?, status), version = COALESCE(?, version),
                config_json = COALESCE(?::jsonb, config_json)
            WHERE id = ?
            """, request.name(), request.strategyType(), request.status(), request.version(),
            request.configJson(), id);
        if (updated == 0) {
            throw new IllegalArgumentException("unknown strategy: " + id);
        }
        audit(principal, "UPDATE_STRATEGY", id, Map.of("status", String.valueOf(request.status())));
        return Map.of("id", id, "updated", updated);
    }

    @PostMapping("/strategies/{id}/status")
    public Map<String, Object> strategyStatus(@org.springframework.web.bind.annotation.PathVariable String id,
                                               @RequestBody StrategyStatusRequest request, Principal principal) {
        int updated = jdbc.update("UPDATE strategies SET status = ? WHERE id = ?", request.status(), id);
        if (updated == 0) {
            throw new IllegalArgumentException("unknown strategy: " + id);
        }
        audit(principal, "STRATEGY_STATUS", id, Map.of("status", request.status()));
        return Map.of("id", id, "status", request.status());
    }

    @PostMapping("/manual/orders/cancel-all")
    public Map<String, Object> cancelAll(@RequestBody(required = false) Map<String, Object> body,
                                         Principal principal) {
        int canceled = jdbc.update("""
            UPDATE orders SET status = 'CANCELED'
            WHERE status IN ('NEW', 'OPEN', 'PARTIAL')
            """);
        audit(principal, "CANCEL_ALL", "*", Map.of("canceled", canceled));
        return Map.of("canceled", canceled, "status", "CANCELED");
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
        ManualOrderPublisher.Result published = manualOrderPublisher.publish(
            nextId, request.accountId(), request.instrumentId(), side, request.price(), request.qty());
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("clientOrderId", nextId);
        out.put("status", "NEW");
        out.put("source", "manual");
        out.put("aeronPublished", published.published());
        out.put("aeronPosition", published.position());
        return out;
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
