package com.quantlink.fin.control.indicator;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * P4 strategy-open gate. A strategy with V2 indicator bindings may only open
 * when every bound indicator has a fresh OK value and its engine/lease is
 * healthy. Close orders bypass this gate by design.
 */
@Service
public class IndicatorGateService {
    public record Decision(boolean allowed, String reason) {
    }

    private final JdbcTemplate jdbc;

    public IndicatorGateService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Decision canOpen(String strategyId, long nowMillis) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT i.indicator_id, i.counterparty_id, l.status, l.event_as_of
            FROM strategy_indicator_binding b
            JOIN indicator i ON i.indicator_id=b.indicator_id
            LEFT JOIN indicator_latest l ON l.indicator_id=i.indicator_id
            WHERE b.strategy_id=? AND b.deployment_id IS NULL
            """, strategyId);
        if (rows.isEmpty()) return new Decision(true, "no bound indicators");
        for (Map<String, Object> row : rows) {
            String indicatorId = String.valueOf(row.get("indicator_id"));
            String counterparty = String.valueOf(row.get("counterparty_id"));
            String status = String.valueOf(row.get("status"));
            if (!"OK".equals(status)) {
                return new Decision(false, "indicator " + indicatorId + " status=" + status);
            }
            Object asOf = row.get("event_as_of");
            Instant instant = asOf instanceof Timestamp ts ? ts.toInstant()
                : asOf instanceof java.time.OffsetDateTime odt ? odt.toInstant() : null;
            if (instant == null || instant.toEpochMilli() < nowMillis - 180_000L) {
                return new Decision(false, "indicator " + indicatorId + " is stale");
            }
            String engine = jdbc.queryForObject(
                "SELECT status FROM indicator_engine WHERE counterparty_id=?",
                String.class, counterparty);
            if (!"ACTIVE".equals(engine)) {
                return new Decision(false, "engine for " + counterparty + " is " + engine);
            }
            String lease = jdbc.queryForObject("""
                SELECT status FROM indicator_lease WHERE counterparty_id=?
                """, String.class, counterparty);
            if (!"ACTIVE".equals(lease)) {
                return new Decision(false, "lease for " + counterparty + " is " + lease);
            }
        }
        return new Decision(true, "ok");
    }
}
