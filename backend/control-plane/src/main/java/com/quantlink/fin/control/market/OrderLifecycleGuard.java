package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.OrderLifecycleMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Surfaces orders that never received an acknowledgement instead of leaving
 * them silently in NEW forever.
 */
@Service
public class OrderLifecycleGuard {
    private final OrderLifecycleMapper orders;
    private final MarketDataBroadcaster broadcaster;
    private final ManualOrderPublisher publisher;
    private final long ackTimeoutSeconds;

    public OrderLifecycleGuard(OrderLifecycleMapper orders, MarketDataBroadcaster broadcaster,
                               ManualOrderPublisher publisher,
                               @Value("${qf.order.ack-timeout-seconds:30}") long ackTimeoutSeconds) {
        this.orders = orders;
        this.broadcaster = broadcaster;
        this.publisher = publisher;
        this.ackTimeoutSeconds = ackTimeoutSeconds;
    }

    @Scheduled(fixedDelay = 10000)
    public void markStaleNewOrders() {
        int updated = orders.markStaleNewOrders(ackTimeoutSeconds);
        if (updated > 0) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"ack-timeout\"}");
        }
        retryFailedCancels();
    }

    private void retryFailedCancels() {
        List<Map<String, Object>> rows = orders.listFailedCancels();
        for (Map<String, Object> row : rows) {
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            ManualOrderPublisher.Result result = publisher.publishCancel(
                clientOrderId, String.valueOf(row.get("account_id")),
                String.valueOf(row.get("instrument_id")));
            orders.updateCancelAttempt(
                result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED", clientOrderId);
        }
        if (!rows.isEmpty()) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"cancel-retry\"}");
        }
    }
}
