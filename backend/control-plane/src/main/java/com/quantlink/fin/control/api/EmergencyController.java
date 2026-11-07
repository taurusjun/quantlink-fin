package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/emergency")
public class EmergencyController {
    public record ReduceOnlyRequest(boolean enabled) {
    }

    public record CancelAllRequest(String scope) {
    }

    private final JdbcTemplate jdbc;
    private final ManualOrderPublisher publisher;

    public EmergencyController(JdbcTemplate jdbc, ManualOrderPublisher publisher) {
        this.jdbc = jdbc;
        this.publisher = publisher;
    }

    @GetMapping("/state")
    public Map<String, Object> state() {
        Map<String, Object> out = new LinkedHashMap<>();
        jdbc.queryForList("SELECT key, value FROM system_state ORDER BY key")
            .forEach(row -> out.put(String.valueOf(row.get("key")), row.get("value")));
        out.put("aeronConnected", publisher.cancelConnected());
        return out;
    }

    @PostMapping("/reduce-only")
    public Map<String, Object> reduceOnly(@RequestBody ReduceOnlyRequest request, Principal principal) {
        jdbc.update("""
            INSERT INTO system_state (key, value, updated_at) VALUES ('reduce_only', ?, now())
            ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
            """, request.enabled() ? "true" : "false");
        audit(principal, "REDUCE_ONLY", request.enabled() ? "ON" : "OFF");
        return Map.of("reduceOnly", request.enabled());
    }

    @PostMapping("/stop-all")
    public Map<String, Object> stopAll(Principal principal) {
        int strategies = jdbc.update("UPDATE strategies SET status = 'PAUSED' WHERE status = 'ACTIVE'");
        int instances = jdbc.update("""
            UPDATE runtime_instances SET status = 'STOP_REQUESTED', updated_at = now()
            WHERE status IN ('UP', 'DEGRADED')
            """);
        audit(principal, "STOP_ALL", strategies + " strategies");
        return Map.of("strategiesPaused", strategies, "instancesRequested", instances,
            "note", "runtime-agent must apply STOP_REQUESTED");
    }

    @PostMapping("/cancel-all")
    public Map<String, Object> cancelAll(@RequestBody(required = false) CancelAllRequest request,
                                         Principal principal) {
        String scope = request == null || request.scope() == null ? "ALL" : request.scope();
        if (!"ALL".equalsIgnoreCase(scope) && !scope.startsWith("account:")
            && !scope.startsWith("instrument:")) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST,
                "scope must be ALL, account:<id> or instrument:<id>");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id
            FROM orders
            WHERE status IN ('NEW', 'OPEN', 'PARTIAL', 'CANCEL_REQUESTED')
            ORDER BY client_order_id
            """);
        List<Map<String, Object>> receipts = new ArrayList<>();
        int published = 0;
        int failed = 0;
        for (Map<String, Object> row : rows) {
            String accountId = String.valueOf(row.get("account_id"));
            String instrumentId = String.valueOf(row.get("instrument_id"));
            if (!inScope(scope, accountId, instrumentId)) {
                continue;
            }
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            ManualOrderPublisher.Result result = publisher.publishCancel(
                clientOrderId, accountId, instrumentId);
            String status = result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
            if (result.published()) {
                published++;
            } else {
                failed++;
            }
            jdbc.update("UPDATE orders SET status = ? WHERE client_order_id = ?", status, clientOrderId);
            Map<String, Object> receipt = new LinkedHashMap<>();
            receipt.put("clientOrderId", clientOrderId);
            receipt.put("instrumentId", instrumentId);
            receipt.put("published", result.published());
            receipt.put("status", status);
            receipts.add(receipt);
        }
        audit(principal, "CANCEL_ALL", scope);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scope", scope);
        out.put("total", receipts.size());
        out.put("published", published);
        out.put("failed", failed);
        out.put("aeronConnected", publisher.cancelConnected());
        out.put("receipts", receipts);
        if (!publisher.cancelConnected()) {
            out.put("warning", "Aeron 未连接：仅记录 CANCEL_FAILED，未发送撤单指令");
        }
        return out;
    }

    private static boolean inScope(String scope, String accountId, String instrumentId) {
        if (scope == null || scope.isBlank() || "ALL".equalsIgnoreCase(scope)) {
            return true;
        }
        if (scope.startsWith("account:")) {
            return scope.substring("account:".length()).equals(accountId);
        }
        if (scope.startsWith("instrument:")) {
            return scope.substring("instrument:".length()).equals(instrumentId);
        }
        return false;
    }

    private void audit(Principal principal, String action, String target) {
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, ?, ?, '{}'::jsonb)
            """, principal == null ? "anonymous" : principal.getName(), action, target);
    }
}
