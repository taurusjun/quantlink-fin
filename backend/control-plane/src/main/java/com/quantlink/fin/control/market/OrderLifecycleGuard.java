package com.quantlink.fin.control.market;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final JdbcTemplate jdbc;
    private final MarketDataBroadcaster broadcaster;
    private final ManualOrderPublisher publisher;
    private final long ackTimeoutSeconds;

    public OrderLifecycleGuard(JdbcTemplate jdbc, MarketDataBroadcaster broadcaster,
                               ManualOrderPublisher publisher,
                               @Value("${qf.order.ack-timeout-seconds:30}") long ackTimeoutSeconds) {
        this.jdbc = jdbc;
        this.broadcaster = broadcaster;
        this.publisher = publisher;
        this.ackTimeoutSeconds = ackTimeoutSeconds;
    }

    @Scheduled(fixedDelay = 10000)
    public void markStaleNewOrders() {
        int updated = jdbc.update("""
            UPDATE orders SET status = 'ACK_TIMEOUT'
            WHERE status = 'NEW' AND source = 'manual'
              AND created_at < now() - (? * interval '1 second')
            """, ackTimeoutSeconds);
        if (updated > 0) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"ack-timeout\"}");
        }
        retryFailedCancels();
    }

    private void retryFailedCancels() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id
            FROM orders
            WHERE status = 'CANCEL_FAILED' AND cancel_attempts < 3
              AND created_at < now() - interval '10 seconds'
            ORDER BY client_order_id
            LIMIT 50
            """);
        for (Map<String, Object> row : rows) {
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            ManualOrderPublisher.Result result = publisher.publishCancel(
                clientOrderId, String.valueOf(row.get("account_id")),
                String.valueOf(row.get("instrument_id")));
            jdbc.update("""
                UPDATE orders SET status = ?, cancel_attempts = cancel_attempts + 1
                WHERE client_order_id = ?
                """, result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED", clientOrderId);
        }
        if (!rows.isEmpty()) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"cancel-retry\"}");
        }
    }
}
