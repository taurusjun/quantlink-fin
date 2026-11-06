package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/indicators")
public class IndicatorController {
    public record IndicatorRequest(
        String id,
        String name,
        String indicatorType,
        String symbol,
        String strategyId,
        String timeframe,
        String paramsJson,
        String unit,
        String color,
        Double warningThreshold,
        Double criticalThreshold,
        Boolean enabled
    ) {
    }

    public record ValueRequest(Double value, String status, String message) {
    }

    private final JdbcTemplate jdbc;

    public IndicatorController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return jdbc.queryForList("""
            SELECT d.id, d.name, d.indicator_type, d.symbol, d.strategy_id, d.timeframe,
                   d.params_json::text AS params_json, d.unit, d.color,
                   d.warning_threshold, d.critical_threshold, d.enabled,
                   v.value, v.status, v.message, v.ts AS value_ts
            FROM indicator_defs d
            LEFT JOIN LATERAL (
                SELECT value, status, message, ts
                FROM indicator_values
                WHERE indicator_id = d.id
                ORDER BY ts DESC LIMIT 1
            ) v ON TRUE
            ORDER BY d.id
            """);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable String id) {
        return jdbc.queryForMap("""
            SELECT d.id, d.name, d.indicator_type, d.symbol, d.strategy_id, d.timeframe,
                   d.params_json::text AS params_json, d.unit, d.color,
                   d.warning_threshold, d.critical_threshold, d.enabled,
                   v.value, v.status, v.message, v.ts AS value_ts
            FROM indicator_defs d
            LEFT JOIN LATERAL (
                SELECT value, status, message, ts
                FROM indicator_values
                WHERE indicator_id = d.id
                ORDER BY ts DESC LIMIT 1
            ) v ON TRUE
            WHERE d.id = ?
            """, id);
    }

    @GetMapping("/{id}/history")
    public List<Map<String, Object>> history(@PathVariable String id,
                                             @RequestParam(defaultValue = "60") int limit) {
        int bounded = Math.max(1, Math.min(limit, 1000));
        return jdbc.queryForList("""
            SELECT ts, value, status, message
            FROM indicator_values
            WHERE indicator_id = ?
            ORDER BY ts DESC LIMIT ?
            """, id, bounded);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody IndicatorRequest request, Principal principal) {
        jdbc.update("""
            INSERT INTO indicator_defs
                (id, name, indicator_type, symbol, strategy_id, timeframe, params_json, unit, color,
                 warning_threshold, critical_threshold, enabled)
            VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
            """, request.id(), request.name(), request.indicatorType(), request.symbol(),
            request.strategyId(),
            request.timeframe() == null ? "1m" : request.timeframe(),
            request.paramsJson() == null ? "{}" : request.paramsJson(),
            request.unit() == null ? "" : request.unit(),
            request.color() == null ? "#f5a623" : request.color(),
            request.warningThreshold(), request.criticalThreshold(),
            request.enabled() == null || request.enabled());
        audit(principal, "CREATE_INDICATOR", request.id());
        return Map.of("id", request.id(), "created", true);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody IndicatorRequest request,
                                      Principal principal) {
        int updated = jdbc.update("""
            UPDATE indicator_defs SET
                name = COALESCE(?, name),
                indicator_type = COALESCE(?, indicator_type),
                symbol = COALESCE(?, symbol),
                strategy_id = ?,
                timeframe = COALESCE(?, timeframe),
                params_json = COALESCE(?::jsonb, params_json),
                unit = COALESCE(?, unit),
                color = COALESCE(?, color),
                warning_threshold = COALESCE(?, warning_threshold),
                critical_threshold = COALESCE(?, critical_threshold),
                enabled = COALESCE(?, enabled),
                updated_at = now()
            WHERE id = ?
            """, request.name(), request.indicatorType(), request.symbol(), request.strategyId(), request.timeframe(),
            request.paramsJson(), request.unit(), request.color(),
            request.warningThreshold(), request.criticalThreshold(), request.enabled(), id);
        if (updated == 0) {
            throw new IllegalArgumentException("unknown indicator: " + id);
        }
        audit(principal, "UPDATE_INDICATOR", id);
        return Map.of("id", id, "updated", updated);
    }

    @PostMapping("/{id}/values")
    public Map<String, Object> value(@PathVariable String id, @RequestBody ValueRequest request) {
        jdbc.update("""
            INSERT INTO indicator_values (indicator_id, value, status, message)
            VALUES (?, ?, ?, ?)
            """, id, request.value(), request.status() == null ? "OK" : request.status(),
            request.message() == null ? "" : request.message());
        return Map.of("id", id, "accepted", true);
    }

    private void audit(Principal principal, String action, String target) {
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, ?, ?, '{}'::jsonb)
            """, principal == null ? "anonymous" : principal.getName(), action, target);
    }
}
