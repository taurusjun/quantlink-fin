package com.quantlink.fin.control.market;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyExecutionMapper;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.List;
import java.util.Map;

@Service
public class StrategyExecutionService {
    private final StrategyExecutionMapper executions;
    private final StrategyOrderMapper riskOrders;
    private final AccountRiskLimitMapper accountRiskLimits;
    private final AuditMapper auditMapper;
    private final SimExchangeService simExchange;
    private final MarketDataBroadcaster broadcaster;
    private final ManualOrderPublisher orderPublisher;
    private final TradingCalendarService tradingCalendar;
    private final boolean canaryEnabled;
    private final int defaultMaxOpenOrders;
    private final int defaultMaxPosition;
    private final long orderTtlSeconds;

    public StrategyExecutionService(StrategyExecutionMapper executions,
                                    StrategyOrderMapper riskOrders,
                                    AccountRiskLimitMapper accountRiskLimits,
                                    AuditMapper auditMapper,
                                    SimExchangeService simExchange,
                                    MarketDataBroadcaster broadcaster,
                                    ManualOrderPublisher orderPublisher,
                                    TradingCalendarService tradingCalendar,
                                    @Value("${qf.strategy.canary:false}") boolean canaryEnabled,
                                    @Value("${qf.environment:SHADOW}") String environment,
                                    @Value("${qf.strategy.max-open-orders:20}") int defaultMaxOpenOrders,
                                    @Value("${qf.strategy.max-position:20}") int defaultMaxPosition,
                                    @Value("${qf.strategy.order-ttl-seconds:60}") long orderTtlSeconds) {
        this.executions = executions;
        this.riskOrders = riskOrders;
        this.accountRiskLimits = accountRiskLimits;
        this.auditMapper = auditMapper;
        this.simExchange = simExchange;
        this.broadcaster = broadcaster;
        this.orderPublisher = orderPublisher;
        this.tradingCalendar = tradingCalendar;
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
        Map<String, Object> accountLimit = accountRiskLimits.find(accountId);
        if (accountLimit == null) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId
                + "\",\"reason\":\"account-limit-missing\"}");
            return null;
        }
        int accountMaxOpen = configInt(accountLimit, "max_open_orders", 0);
        if (accountMaxOpen > 0
            && riskOrders.countOpenOrdersByAccount(accountId) >= accountMaxOpen) {
            return null;
        }
        int accountMaxTraded = configInt(accountLimit, "max_traded_qty", 0);
        if (accountMaxTraded > 0
            && riskOrders.tradedQtyByAccount(accountId,
                tradingCalendar.tradingDayForNow().toString()) + qty > accountMaxTraded) {
            return null;
        }
        int accountMaxGross = configInt(accountLimit, "max_gross_position", 0);
        if (accountMaxGross > 0
            && riskOrders.grossPositionByAccount(accountId) + qty > accountMaxGross) {
            return null;
        }
        Long id = executions.nextOrderId();
        executions.insertOrder(id, accountId, instrumentId, side, price, qty, strategyId,
            tradingCalendar.tradingDayForNow().toString());
        SimExchangeService.Result result = simExchange.submit(
            accountId, instrumentId, side, price, qty);
        executions.updateOrderFill(result.status(), result.filledQty(), id);
        simExchange.applyImmediateFills(id, result.fills());
        auditMapper.insert("strategy-engine", "CANARY_ORDER", strategyId,
            "{\"clientOrderId\":" + id + ",\"signal\":\"" + signal + "\"}");
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"order\"}");
        return id;
    }

    private int configInt(Map<String, Object> row, String key, int fallback) {
        Object value = row.get(key);
        return value instanceof Number number ? number.intValue() : fallback;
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
