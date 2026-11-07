package com.quantlink.fin.control.api;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.EmergencyMapper;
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

    private final EmergencyMapper mapper;
    private final AuditMapper auditMapper;
    private final ManualOrderPublisher publisher;

    public EmergencyController(EmergencyMapper mapper, AuditMapper auditMapper,
                               ManualOrderPublisher publisher) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
        this.publisher = publisher;
    }

    @GetMapping("/state")
    public Map<String, Object> state() {
        Map<String, Object> out = new LinkedHashMap<>();
        mapper.listSystemState()
            .forEach(row -> out.put(String.valueOf(row.get("key")), row.get("value")));
        out.put("aeronConnected", publisher.cancelConnected());
        return out;
    }

    @PostMapping("/reduce-only")
    public Map<String, Object> reduceOnly(@RequestBody ReduceOnlyRequest request, Principal principal) {
        mapper.upsertState("reduce_only", request.enabled() ? "true" : "false");
        audit(principal, "REDUCE_ONLY", request.enabled() ? "ON" : "OFF");
        return Map.of("reduceOnly", request.enabled());
    }

    @PostMapping("/stop-all")
    public Map<String, Object> stopAll(Principal principal) {
        int strategies = mapper.pauseActiveStrategies();
        int instances = mapper.requestStopActiveInstances();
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
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "scope must be ALL, account:<id> or instrument:<id>");
        }
        String scopeType = null;
        String scopeValue = null;
        if (!"ALL".equalsIgnoreCase(scope)) {
            if (scope.startsWith("account:")) {
                scopeType = "account";
                scopeValue = scope.substring("account:".length());
            } else {
                scopeType = "instrument";
                scopeValue = scope.substring("instrument:".length());
            }
        }
        List<Map<String, Object>> rows = mapper.listCancelableOrders(scopeType, scopeValue);
        List<Map<String, Object>> receipts = new ArrayList<>();
        int published = 0;
        int failed = 0;
        for (Map<String, Object> row : rows) {
            String accountId = String.valueOf(row.get("account_id"));
            String instrumentId = String.valueOf(row.get("instrument_id"));
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            ManualOrderPublisher.Result result = publisher.publishCancel(
                clientOrderId, accountId, instrumentId);
            String status = result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
            if (result.published()) {
                published++;
            } else {
                failed++;
            }
            mapper.updateOrderStatus(status, clientOrderId);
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

    private void audit(Principal principal, String action, String target) {
        auditMapper.insert(principal == null ? "anonymous" : principal.getName(),
            action, target, "{}");
    }
}
