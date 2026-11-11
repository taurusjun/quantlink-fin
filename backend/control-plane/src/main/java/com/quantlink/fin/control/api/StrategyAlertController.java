package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyAlertMapper;
import com.quantlink.fin.control.config.RequestIdFilter;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.LinkedHashMap;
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
        String reason,
        String code
    ) {
    }

    private static final String[] ALERT_COLUMNS = {
        "alert_id", "strategy_id", "strategy_name", "ors_id", "account_id",
        "instrument_id", "side", "price", "qty", "reason",
        "severity", "occurrence_count", "last_seen",
        "silenced_until", "silenced_by",
        "status", "created_at", "acked_at", "acked_by"
    };

    private final StrategyAlertMapper mapper;
    private final MarketDataBroadcaster broadcaster;

    public StrategyAlertController(StrategyAlertMapper mapper, MarketDataBroadcaster broadcaster) {
        this.mapper = mapper;
        this.broadcaster = broadcaster;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "NEW") String status,
                                          @RequestParam(defaultValue = "true") boolean today,
                                          @RequestParam(defaultValue = "100") int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        String statusFilter = "ALL".equalsIgnoreCase(status) ? null : status.toUpperCase();
        return withResponseColumns(mapper.list(statusFilter, today, safeLimit), ALERT_COLUMNS);
    }

    /**
     * Alerts are kept for seven days; the UI defaults to today's alerts only.
     */
    @Scheduled(fixedDelay = 3_600_000)
    public void purgeOldAlerts() {
        mapper.purgeOld();
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest request) {
        if (request.strategyId() == null || request.orsId() == null
            || request.instrumentId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "strategyId, orsId and instrumentId are required");
        }
        Map<String, Object> ors = mapper.findOrs(request.orsId());
        if (ors == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown ORS: " + request.orsId());
        }
        String accountId = String.valueOf(ors.get("account_id"));
        String side = request.side() == null ? "" : request.side().toUpperCase();
        String reasonKey = request.code() == null || request.code().isBlank()
            ? (request.reason() == null ? "" : request.reason())
            : request.code().trim();
        String reason = request.reason() == null ? "" : request.reason();
        String fingerprint = (reasonKey + "|" + request.strategyId() + "|"
            + request.instrumentId() + "|" + side);
        if (fingerprint.length() > 240) fingerprint = fingerprint.substring(0, 240);
        String severity = severityFor(reasonKey);
        Map<String, Object> latest = mapper.findLatest(request.strategyId(),
            request.instrumentId(), side, reasonKey);
        if (latest != null) {
            if ("NEW".equals(String.valueOf(latest.get("status")))) {
                long count = mapper.bumpAlert(((Number) latest.get("alert_id")).longValue(),
                    request.price(), request.qty(), reason);
                return Map.of("alertId", latest.get("alert_id"),
                    "status", "NEW", "duplicate", true, "occurrenceCount", count);
            }
            Object silencedUntil = latest.get("silenced_until");
            if (silencedUntil != null
                && ((java.sql.Timestamp) silencedUntil).getTime() > System.currentTimeMillis()) {
                return Map.of("alertId", latest.get("alert_id"), "status", "SILENCED",
                    "duplicate", true, "silenced", true);
            }
            if ("ACK".equals(String.valueOf(latest.get("status")))
                && latest.get("acked_at") != null
                && mapper.ackedWithin30Minutes(latest.get("acked_at"))) {
                return Map.of("alertId", latest.get("alert_id"),
                    "status", "ACK", "duplicate", true, "muted", true);
            }
        }
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        Long alertId = mapper.insertAlert(request.strategyId(), request.orsId(), accountId,
            request.instrumentId(), side, request.price(), request.qty(),
            reason, reasonKey, fingerprint, severity,
            requestId == null ? "unknown" : requestId);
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

    public record SilenceRequest(int minutes) {
    }

    @PostMapping("/{id}/silence")
    public Map<String, Object> silence(@PathVariable long id,
                                       @RequestBody SilenceRequest request,
                                       Principal principal) {
        int minutes = Math.max(1, Math.min(1440, request.minutes()));
        int updated = mapper.silenceAlert(id, minutes,
            principal == null ? "trader" : principal.getName());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown alert: " + id);
        }
        return Map.of("alertId", id, "silencedMinutes", minutes);
    }

    @PostMapping("/{id}/unsilence")
    public Map<String, Object> unsilence(@PathVariable long id) {
        int updated = mapper.unsilenceAlert(id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown alert: " + id);
        }
        return Map.of("alertId", id, "silenced", false);
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, Principal principal) {
        int updated = mapper.ackAlert(id, principal == null ? "trader" : principal.getName());
        if (updated == 0) {
            Map<String, Object> current = mapper.findAlert(id);
            if (current == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown alert: " + id);
            }
            if ("ACK".equals(String.valueOf(current.get("status")))) {
                // A second browser tab or a retry after successful ACK is
                // idempotent; do not surface a misleading 404.
                return Map.of("alertId", id, "status", "ACK", "duplicate", true);
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "alert cannot be acknowledged in status: " + current.get("status"));
        }
        return Map.of("alertId", id, "status", "ACK");
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> {
            Map<String, Object> ordered = new LinkedHashMap<>();
            for (String column : columns) {
                ordered.put(column, row.get(column));
            }
            return ordered;
        }).toList();
    }

    /** P0 = cannot trade, P1 = degraded, P2 = informational. */
    static String severityFor(String code) {
        String value = code == null ? "" : code.toUpperCase();
        if (value.contains("RISK") || value.contains("REJECT") || value.contains("HALT")
            || value.contains("MARGIN") || value.contains("FUND") || value.contains("KILL")) {
            return "P0";
        }
        if (value.startsWith("DATA") || value.contains("INDICATOR")
            || value.contains("DISCONNECT") || value.contains("PNL")) {
            return "P1";
        }
        // Market data staleness blocks new orders, so it is P0 even though the
        // indicator-specific staleness above is only degraded.
        if (value.contains("STALE")) return "P0";
        return "P2";
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
