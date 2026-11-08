package com.quantlink.fin.control.market;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyExecutionMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.List;
import java.util.Map;

@Service
public class StrategyExecutionService {
    private final StrategyExecutionMapper executions;
    private final AuditMapper auditMapper;
    private final SimExchangeService simExchange;
    private final MarketDataBroadcaster broadcaster;
    private final ManualOrderPublisher orderPublisher;
    private final boolean canaryEnabled;
    private final int defaultMaxOpenOrders;
    private final int defaultMaxPosition;
    private final long orderTtlSeconds;

    public StrategyExecutionService(StrategyExecutionMapper executions, AuditMapper auditMapper,
                                    SimExchangeService simExchange,
                                    MarketDataBroadcaster broadcaster,
                                    ManualOrderPublisher orderPublisher,
                                    @Value("${qf.strategy.canary:false}") boolean canaryEnabled,
                                    @Value("${qf.environment:SHADOW}") String environment,
                                    @Value("${qf.strategy.max-open-orders:20}") int defaultMaxOpenOrders,
                                    @Value("${qf.strategy.max-position:20}") int defaultMaxPosition,
                                    @Value("${qf.strategy.order-ttl-seconds:60}") long orderTtlSeconds) {
        this.executions = executions;
        this.auditMapper = auditMapper;
        this.simExchange = simExchange;
        this.broadcaster = broadcaster;
        this.orderPublisher = orderPublisher;
        boolean testEnvironment = "TEST".equalsIgnoreCase(environment)
            || "SIM".equalsIgnoreCase(environment) || "DEV".equalsIgnoreCase(environment);
        this.canaryEnabled = canaryEnabled && testEnvironment;
        if (canaryEnabled && !testEnvironment) {
            System.err.println("[canary] disabled outside TEST environment: " + environment);
        }
        this.defaultMaxOpenOrders = defaultMaxOpenOrders;
        this.defaultMaxPosition = defaultMaxPosition;
        this.orderTtlSeconds = orderTtlSeconds;
    }

    public boolean canaryEnabled() {
        return canaryEnabled && simExchange.enabled();
    }

    public Long submit(String strategyId, String accountId, String instrumentId,
                       String side, double price, int qty, String signal) {
        Boolean active = executions.strategyActive(strategyId);
        if (!Boolean.TRUE.equals(active) || !canaryEnabled()) {
            return null;
        }
        int maxOpen = configInt(strategyId, "maxOpenOrders", defaultMaxOpenOrders);
        int maxPosition = configInt(strategyId, "maxPosition", defaultMaxPosition);
        long openOrders = executions.countOpenOrders(strategyId);
        int signedQty = "B".equalsIgnoreCase(side) ? qty : -qty;
        int net = executions.netTradedQty(strategyId);
        if (openOrders >= maxOpen) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"max-open-orders\"}");
            return null;
        }
        if (Math.abs(net + signedQty) > maxPosition) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"max-position\"}");
            return null;
        }
        Long id = executions.nextOrderId();
        executions.insertOrder(id, accountId, instrumentId, side, price, qty, strategyId);
        SimExchangeService.Result result = simExchange.submit(
            accountId, instrumentId, side, price, qty);
        executions.updateOrderFill(result.status(), result.filledQty(), id);
        int fillIndex = 0;
        for (SimExchangeService.FillView fill : result.fills()) {
            executions.insertTrade("STR-" + id + "-" + (++fillIndex), accountId,
                java.time.LocalDate.now().toString(), id, instrumentId,
                fill.side(), fill.price(), fill.qty());
        }
        var position = simExchange.position(accountId, instrumentId);
        executions.upsertPositionNet(accountId, instrumentId,
            Math.max(0, position.netQty()), Math.max(0, -position.netQty()), position.avgPrice());
        auditMapper.insert("strategy-engine", "CANARY_ORDER", strategyId,
            "{\"clientOrderId\":" + id + ",\"signal\":\"" + signal + "\"}");
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"order\"}");
        return id;
    }

    private int configInt(String strategyId, String key, int fallback) {
        try {
            Integer value = executions.configInt(strategyId, key);
            return value == null ? fallback : value;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    @Scheduled(fixedDelay = 5000)
    public void expireStaleOrders() {
        List<Map<String, Object>> stale = executions.listStaleOrders(orderTtlSeconds);
        for (Map<String, Object> row : stale) {
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            String venue = String.valueOf(row.get("venue"));
            if ("SIM".equals(venue) || "SIMLOCAL".equals(venue)) {
                executions.cancelOrder(clientOrderId);
            } else {
                ManualOrderPublisher.Result result = orderPublisher.publishCancel(
                    clientOrderId, String.valueOf(row.get("account_id")), String.valueOf(row.get("instrument_id")));
                executions.updateOrderStatus(
                    result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED", clientOrderId);
            }
        }
        if (!stale.isEmpty()) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"ttl-cancel\"}");
        }
    }
}
