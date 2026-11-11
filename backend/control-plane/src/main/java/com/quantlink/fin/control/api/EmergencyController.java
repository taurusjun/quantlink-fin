package com.quantlink.fin.control.api;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.EmergencyMapper;
import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import com.quantlink.fin.control.mapper.TradingMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.control.market.StrategyOrderService;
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
    public record ReduceOnlyRequest(boolean enabled, String accountId, String instrumentId) {
    }

    public record CancelAllRequest(String scope) {
    }

    public record ScopeRequest(String scope, String strategyId, String accountId) {
    }

    private final EmergencyMapper mapper;
    private final AuditMapper auditMapper;
    private final ManualOrderPublisher publisher;
    private final StrategyPositionMapper positionMapper;
    private final StrategyOrderService orderService;
    private final TradingMapper trading;
    private final MarketDataService marketData;

    public EmergencyController(EmergencyMapper mapper, AuditMapper auditMapper,
                               ManualOrderPublisher publisher,
                               StrategyPositionMapper positionMapper,
                               StrategyOrderService orderService,
                               TradingMapper trading,
                               MarketDataService marketData) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
        this.publisher = publisher;
        this.positionMapper = positionMapper;
        this.orderService = orderService;
        this.trading = trading;
        this.marketData = marketData;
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
        String stateKey = request.accountId() == null || request.accountId().isBlank()
            ? "reduce_only" : "reduce_only:account:" + request.accountId();
        mapper.upsertState(stateKey, request.enabled() ? "true" : "false");
        List<Map<String, Object>> canceled = new ArrayList<>();
        if (request.enabled()) {
            for (Map<String, Object> row : mapper.listOpenOffsetOrders(
                request.accountId(), request.instrumentId())) {
                long clientOrderId = ((Number) row.get("client_order_id")).longValue();
                String accountId = String.valueOf(row.get("account_id"));
                String instrumentId = String.valueOf(row.get("instrument_id"));
                ManualOrderPublisher.Result result = publisher.publishCancel(
                    clientOrderId, accountId, instrumentId);
                String status = result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
                mapper.updateOrderStatus(status, clientOrderId);
                canceled.add(Map.of("clientOrderId", clientOrderId,
                    "status", status, "published", result.published()));
            }
        }
        audit(principal, "REDUCE_ONLY", request.enabled() ? "ON" : "OFF");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reduceOnly", request.enabled());
        out.put("canceled", canceled);
        return out;
    }

    @PostMapping("/stop-all")
    public Map<String, Object> stopAll(Principal principal) {
        List<String> activeStrategies = mapper.listActiveStrategyIds();
        int strategies = mapper.pauseActiveStrategies();
        int deployments = mapper.pauseActiveDeployments();
        Map<String, Object> cancellations = cancelAll(new CancelAllRequest("ALL"), principal);
        List<Map<String, Object>> flattenResults = new ArrayList<>();
        for (String strategyId : activeStrategies) {
            try {
                flattenResults.add(flattenStrategy(Map.of("strategyId", strategyId), principal));
            } catch (Exception ex) {
                flattenResults.add(Map.of("strategyId", strategyId, "status", "FAILED",
                    "error", ex.getMessage() == null ? ex.toString() : ex.getMessage()));
            }
        }
        // Stop the processes only after cancel/flatten attempts; the Agent's
        // drain remains the final safety net.
        int instances = mapper.requestStopActiveInstances();
        audit(principal, "STOP_ALL", strategies + " strategies / " + deployments + " deployments");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategiesPaused", strategies);
        out.put("deploymentsPaused", deployments);
        out.put("instancesRequested", instances);
        out.put("cancellations", cancellations);
        out.put("flatten", flattenResults);
        out.put("note", "STOP_ALL pauses strategies/deployments, cancel-all, then flatten each active strategy");
        return out;
    }

    @PostMapping("/stop")
    public Map<String, Object> stop(@RequestBody ScopeRequest request, Principal principal) {
        String scope = request.scope() == null ? "ALL" : request.scope().trim().toUpperCase();
        if ("ALL".equals(scope)) return stopAll(principal);
        if ("STRATEGY".equals(scope)) {
            String strategyId = require(request.strategyId(), "strategyId");
            int strategies = mapper.pauseStrategy(strategyId);
            int deployments = mapper.pauseDeploymentsByStrategy(strategyId);
            Map<String, Object> cancellations = cancelAll(
                new CancelAllRequest("strategy:" + strategyId), principal);
            Map<String, Object> flat = flattenStrategy(Map.of("strategyId", strategyId), principal);
            audit(principal, "STOP_STRATEGY", strategyId);
            return Map.of("scope", scope, "strategyId", strategyId,
                "strategiesPaused", strategies, "deploymentsPaused", deployments,
                "cancellations", cancellations, "flatten", flat);
        }
        if ("ACCOUNT".equals(scope)) {
            String accountId = require(request.accountId(), "accountId");
            List<String> strategyIds = mapper.listStrategyIdsByAccount(accountId);
            int strategies = mapper.pauseStrategiesForAccount(accountId);
            int deployments = mapper.pauseDeploymentsForAccount(accountId);
            Map<String, Object> cancellations = cancelAll(
                new CancelAllRequest("account:" + accountId), principal);
            List<Map<String, Object>> flat = new ArrayList<>();
            for (String strategyId : strategyIds) {
                try {
                    flat.add(flattenStrategy(Map.of("strategyId", strategyId), principal));
                } catch (Exception ex) {
                    flat.add(Map.of("strategyId", strategyId, "status", "FAILED",
                        "error", ex.getMessage() == null ? ex.toString() : ex.getMessage()));
                }
            }
            audit(principal, "STOP_ACCOUNT", accountId);
            return Map.of("scope", scope, "accountId", accountId,
                "strategiesPaused", strategies, "deploymentsPaused", deployments,
                "cancellations", cancellations, "flatten", flat);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "scope must be STRATEGY, ACCOUNT or ALL");
    }

    @PostMapping("/flatten")
    public Map<String, Object> flatten(@RequestBody ScopeRequest request, Principal principal) {
        String scope = request.scope() == null ? "STRATEGY" : request.scope().trim().toUpperCase();
        List<String> strategyIds;
        if ("STRATEGY".equals(scope)) {
            strategyIds = List.of(require(request.strategyId(), "strategyId"));
        } else if ("ACCOUNT".equals(scope)) {
            strategyIds = mapper.listStrategyIdsByAccount(require(request.accountId(), "accountId"));
        } else if ("ALL".equals(scope)) {
            strategyIds = mapper.listAllStrategyIds();
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "scope must be STRATEGY, ACCOUNT or ALL");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (String strategyId : strategyIds) {
            try {
                results.add(flattenStrategy(Map.of("strategyId", strategyId), principal));
            } catch (Exception ex) {
                results.add(Map.of("strategyId", strategyId, "status", "FAILED",
                    "error", ex.getMessage() == null ? ex.toString() : ex.getMessage()));
            }
        }
        return Map.of("scope", scope, "strategies", strategyIds, "results", results);
    }

    @PostMapping("/cancel-all")
    public Map<String, Object> cancelAll(@RequestBody(required = false) CancelAllRequest request,
                                         Principal principal) {
        String scope = request == null || request.scope() == null ? "ALL" : request.scope();
        if (!"ALL".equalsIgnoreCase(scope) && !scope.startsWith("account:")
            && !scope.startsWith("instrument:") && !scope.startsWith("strategy:")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "scope must be ALL, strategy:<id>, account:<id> or instrument:<id>");
        }
        String scopeType = null;
        String scopeValue = null;
        if (!"ALL".equalsIgnoreCase(scope)) {
            if (scope.startsWith("account:")) {
                scopeType = "account";
                scopeValue = scope.substring("account:".length());
            } else if (scope.startsWith("strategy:")) {
                scopeType = "strategy";
                scopeValue = scope.substring("strategy:".length());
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

    @PostMapping("/flatten-strategy")
    public Map<String, Object> flattenStrategy(@RequestBody Map<String, Object> request,
                                               Principal principal) {
        String strategyId = request.get("strategyId") == null
            ? "" : String.valueOf(request.get("strategyId")).trim();
        if (strategyId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId is required");
        }
        String orsId = mapper.findStrategyOrs(strategyId);
        if (orsId == null || orsId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy has no deployment/ORS: " + strategyId);
        }

        List<Map<String, Object>> cancelReceipts = new ArrayList<>();
        for (Map<String, Object> row : mapper.listCancelableOrdersByStrategy(strategyId)) {
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            String accountId = String.valueOf(row.get("account_id"));
            String instrumentId = String.valueOf(row.get("instrument_id"));
            ManualOrderPublisher.Result result = publisher.publishCancel(
                clientOrderId, accountId, instrumentId);
            String status = result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
            mapper.updateOrderStatus(status, clientOrderId);
            cancelReceipts.add(Map.of("clientOrderId", clientOrderId, "status", status));
        }

        List<Map<String, Object>> closeReceipts = new ArrayList<>();
        for (Map<String, Object> position : positionMapper.listByStrategy(strategyId)) {
            String instrumentId = String.valueOf(position.get("instrument_id"));
            int longQty = intValue(position.get("long_qty"));
            int shortQty = intValue(position.get("short_qty"));
            if (longQty <= 0 && shortQty <= 0) continue;
            List<Map<String, Object>> instruments = trading.findInstrument(instrumentId);
            String exchange = instruments.isEmpty() ? ""
                : String.valueOf(instruments.get(0).get("exchange"));
            String counterparty = String.valueOf(position.get("counterparty_id"));
            boolean split = "SHFE".equalsIgnoreCase(exchange)
                || "INE".equalsIgnoreCase(exchange);
            MarketDataService.Tick tick = marketData.tick(counterparty, exchange, instrumentId);
            if (tick == null) {
                closeReceipts.add(Map.of("instrumentId", instrumentId,
                    "status", "SKIPPED_NO_PRICE"));
                continue;
            }
            List<CloseLeg> legs = new ArrayList<>();
            if (split) {
                int todayLong = intValue(position.get("today_long"));
                int todayShort = intValue(position.get("today_short"));
                int yesterdayLong = intValue(position.get("yesterday_long"));
                int yesterdayShort = intValue(position.get("yesterday_short"));
                if (todayLong > 0) legs.add(new CloseLeg("S", "CLOSE_TODAY", todayLong));
                if (yesterdayLong > 0) {
                    legs.add(new CloseLeg("S", "CLOSE_YESTERDAY", yesterdayLong));
                }
                if (todayShort > 0) legs.add(new CloseLeg("B", "CLOSE_TODAY", todayShort));
                if (yesterdayShort > 0) {
                    legs.add(new CloseLeg("B", "CLOSE_YESTERDAY", yesterdayShort));
                }
            } else {
                if (longQty > 0) legs.add(new CloseLeg("S", "CLOSE", longQty));
                if (shortQty > 0) legs.add(new CloseLeg("B", "CLOSE", shortQty));
            }
            for (CloseLeg leg : legs) {
                double price = "S".equals(leg.side()) ? tick.bidPrice() : tick.askPrice();
                if (price <= 0) {
                    closeReceipts.add(Map.of("instrumentId", instrumentId,
                        "side", leg.side(), "offset", leg.offset(),
                        "status", "SKIPPED_NO_PRICE"));
                    continue;
                }
                try {
                    Map<String, Object> result = orderService.submit(
                        new StrategyOrderService.Request(strategyId, orsId, null, instrumentId,
                            leg.side(), price, leg.qty(), leg.offset(), "FAK",
                            "EMERGENCY_FLATTEN"), principal);
                    closeReceipts.add(Map.of("instrumentId", instrumentId,
                        "side", leg.side(), "offset", leg.offset(), "qty", leg.qty(),
                        "status", result.get("status"),
                        "clientOrderId", result.get("clientOrderId")));
                } catch (Exception ex) {
                    closeReceipts.add(Map.of("instrumentId", instrumentId,
                        "side", leg.side(), "offset", leg.offset(), "qty", leg.qty(),
                        "status", "FAILED",
                        "error", ex.getMessage() == null ? ex.toString() : ex.getMessage()));
                }
            }
        }
        audit(principal, "FLATTEN_STRATEGY", strategyId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategyId", strategyId);
        out.put("canceled", cancelReceipts);
        out.put("closed", closeReceipts);
        return out;
    }

    private record CloseLeg(String side, String offset, int qty) {
    }

    private static String require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        }
        return value.trim();
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private void audit(Principal principal, String action, String target) {
        auditMapper.insert(principal == null ? "anonymous" : principal.getName(),
            action, target, "{}");
    }
}
