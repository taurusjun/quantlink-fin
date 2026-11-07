package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Alerts emitted by an INACTIVE strategy. The strategy runner always evaluates
 * indicators; only ACTIVE deployments may send orders, while INACTIVE ones
 * produce these alerts for a trader to review and manually act on.
 */
@RestController
@RequestMapping("/api/v1/strategy/alerts")
public class StrategyAlertController {
    public record CreateRequest(
        String strategyId,
        String orsId,
        String instrumentId,
        String side,
        double price,
        int qty,
        String reason
    ) {
    }

    private final JdbcTemplate jdbc;
    private final MarketDataBroadcaster broadcaster;

    public StrategyAlertController(JdbcTemplate jdbc, MarketDataBroadcaster broadcaster) {
        this.jdbc = jdbc;
        this.broadcaster = broadcaster;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "NEW") String status,
                                          @RequestParam(defaultValue = "true") boolean today,
                                          @RequestParam(defaultValue = "100") int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        StringBuilder sql = new StringBuilder("""
            SELECT a.alert_id, a.strategy_id, a.ors_id, a.account_id,
                   a.instrument_id, a.side, a.price, a.qty, a.reason,
                   a.status, a.created_at, a.acked_at, a.acked_by
            FROM strategy_alerts a
            WHERE 1 = 1
            """);
        List<Object> args = new ArrayList<>();
        if (!"ALL".equalsIgnoreCase(status)) {
            sql.append(" AND a.status = ?");
            args.add(status.toUpperCase());
        }
        if (today) {
            sql.append("""
                 AND a.created_at >= date_trunc('day', now() AT TIME ZONE 'Asia/Shanghai')
                     AT TIME ZONE 'Asia/Shanghai'
                """);
        }
        sql.append(" ORDER BY a.alert_id DESC LIMIT ?");
        args.add(safeLimit);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    /**
     * Alerts are kept for seven days; the UI defaults to today's alerts only.
     */
    @Scheduled(fixedDelay = 3_600_000)
    public void purgeOldAlerts() {
        jdbc.update("DELETE FROM strategy_alerts WHERE created_at < now() - interval '7 days'");
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest request) {
        if (request.strategyId() == null || request.orsId() == null
            || request.instrumentId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "strategyId, orsId and instrumentId are required");
        }
        List<Map<String, Object>> ors = jdbc.queryForList("""
            SELECT ors_id, account_id FROM ors_instances WHERE ors_id = ?
            """, request.orsId());
        if (ors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown ORS: " + request.orsId());
        }
        String accountId = String.valueOf(ors.get(0).get("account_id"));
        List<Map<String, Object>> existing = jdbc.queryForList("""
            SELECT alert_id, status, acked_at FROM strategy_alerts
            WHERE strategy_id = ? AND instrument_id = ? AND side = ?
            ORDER BY alert_id DESC LIMIT 1
            """, request.strategyId(), request.instrumentId(),
            request.side() == null ? "" : request.side().toUpperCase());
        if (!existing.isEmpty()) {
            Map<String, Object> latest = existing.get(0);
            if ("NEW".equals(String.valueOf(latest.get("status")))) {
                return Map.of("alertId", latest.get("alert_id"),
                    "status", "NEW", "duplicate", true);
            }
            if ("ACK".equals(String.valueOf(latest.get("status")))
                && latest.get("acked_at") != null
                && jdbc.queryForObject("""
                    SELECT ?::timestamptz > now() - interval '30 minutes'
                    """, Boolean.class, latest.get("acked_at"))) {
                return Map.of("alertId", latest.get("alert_id"),
                    "status", "ACK", "duplicate", true, "muted", true);
            }
        }
        Long alertId = jdbc.queryForObject("""
            INSERT INTO strategy_alerts
                (strategy_id, ors_id, account_id, instrument_id, side, price, qty, reason)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING alert_id
            """, Long.class, request.strategyId(), request.orsId(), accountId,
            request.instrumentId(), request.side() == null ? "" : request.side().toUpperCase(),
            request.price(), request.qty(), request.reason() == null ? "" : request.reason());
        String json = "{\"type\":\"strategy-alert\",\"alertId\":" + alertId
            + ",\"strategyId\":\"" + escape(request.strategyId())
            + "\",\"instrumentId\":\"" + escape(request.instrumentId())
            + "\",\"side\":\"" + escape(request.side())
            + "\",\"price\":" + request.price()
            + ",\"qty\":" + request.qty()
            + ",\"reason\":\"" + escape(request.reason()) + "\"}";
        broadcaster.broadcast(json);
        return Map.of("alertId", alertId, "status", "NEW");
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, Principal principal) {
        int updated = jdbc.update("""
            UPDATE strategy_alerts
            SET status = 'ACK', acked_at = now(), acked_by = ?
            WHERE alert_id = ? AND status = 'NEW'
            """, principal == null ? "trader" : principal.getName(), id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unacknowledged alert: " + id);
        }
        return Map.of("alertId", id, "status", "ACK");
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
