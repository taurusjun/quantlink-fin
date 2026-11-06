package com.quantlink.fin.control.market;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Surfaces orders that never received an acknowledgement instead of leaving
 * them silently in NEW forever.
 */
@Service
public class OrderLifecycleGuard {
    private final JdbcTemplate jdbc;
    private final MarketDataBroadcaster broadcaster;
    private final long ackTimeoutSeconds;

    public OrderLifecycleGuard(JdbcTemplate jdbc, MarketDataBroadcaster broadcaster,
                               @Value("${qf.order.ack-timeout-seconds:30}") long ackTimeoutSeconds) {
        this.jdbc = jdbc;
        this.broadcaster = broadcaster;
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
    }
}
