package com.quantlink.fin.control.market;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.StrategyOrderExpiryMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Expires stale strategy orders. The legacy in-process canary execution path
 * has been retired; every new strategy order goes through runtime-runner and
 * the venue Aeron/SBE contract.
 */
@Service
public class StrategyOrderExpiryService {
    private final StrategyOrderExpiryMapper executions;
    private final MarketDataBroadcaster broadcaster;
    private final ManualOrderPublisher orderPublisher;
    private final long orderTtlSeconds;

    public StrategyOrderExpiryService(StrategyOrderExpiryMapper executions,
                                      MarketDataBroadcaster broadcaster,
                                      ManualOrderPublisher orderPublisher,
                                      @Value("${qf.strategy.order-ttl-seconds:60}") long orderTtlSeconds) {
        this.executions = executions;
        this.broadcaster = broadcaster;
        this.orderPublisher = orderPublisher;
        this.orderTtlSeconds = orderTtlSeconds;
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
