package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.IndicatorMapper;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.LinkedHashMap;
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

    private static final String[] INDICATOR_COLUMNS = {
        "id", "name", "indicator_type", "symbol", "strategy_id", "timeframe", "params_json",
        "unit", "color", "warning_threshold", "critical_threshold", "enabled",
        "value", "status", "message", "value_ts"
    };
    private static final String[] HISTORY_COLUMNS = {
        "ts", "value", "status", "message"
    };

    private final IndicatorMapper mapper;
    private final AuditMapper auditMapper;

    public IndicatorController(IndicatorMapper mapper, AuditMapper auditMapper) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return withResponseColumns(mapper.listAll(), INDICATOR_COLUMNS);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable String id) {
        Map<String, Object> row = mapper.findById(id);
        if (row == null) {
            throw new EmptyResultDataAccessException(1);
        }
        return withResponseColumns(row, INDICATOR_COLUMNS);
    }

    @GetMapping("/{id}/history")
    public List<Map<String, Object>> history(@PathVariable String id,
                                             @RequestParam(defaultValue = "60") int limit) {
        int bounded = Math.max(1, Math.min(limit, 1000));
        return withResponseColumns(mapper.history(id, bounded), HISTORY_COLUMNS);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody IndicatorRequest request, Principal principal) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", request.id());
        row.put("name", request.name());
        row.put("indicatorType", request.indicatorType());
        row.put("symbol", request.symbol());
        row.put("strategyId", request.strategyId());
        row.put("timeframe", request.timeframe() == null ? "1m" : request.timeframe());
        row.put("paramsJson", request.paramsJson() == null ? "{}" : request.paramsJson());
        row.put("unit", request.unit() == null ? "" : request.unit());
        row.put("color", request.color() == null ? "#f5a623" : request.color());
        row.put("warningThreshold", request.warningThreshold());
        row.put("criticalThreshold", request.criticalThreshold());
        row.put("enabled", request.enabled() == null || request.enabled());
        mapper.insert(row);
        audit(principal, "CREATE_INDICATOR", request.id());
        return Map.of("id", request.id(), "created", true);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody IndicatorRequest request,
                                      Principal principal) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("name", request.name());
        row.put("indicatorType", request.indicatorType());
        row.put("symbol", request.symbol());
        row.put("strategyId", request.strategyId());
        row.put("timeframe", request.timeframe());
        row.put("paramsJson", request.paramsJson());
        row.put("unit", request.unit());
        row.put("color", request.color());
        row.put("warningThreshold", request.warningThreshold());
        row.put("criticalThreshold", request.criticalThreshold());
        row.put("enabled", request.enabled());
        int updated = mapper.update(row);
        if (updated == 0) {
            throw new IllegalArgumentException("unknown indicator: " + id);
        }
        audit(principal, "UPDATE_INDICATOR", id);
        return Map.of("id", id, "updated", updated);
    }

    @PostMapping("/{id}/values")
    public Map<String, Object> value(@PathVariable String id, @RequestBody ValueRequest request) {
        mapper.insertValue(id, request.value(),
            request.status() == null ? "OK" : request.status(),
            request.message() == null ? "" : request.message());
        return Map.of("id", id, "accepted", true);
    }

    private void audit(Principal principal, String action, String target) {
        auditMapper.insert(principal == null ? "anonymous" : principal.getName(), action, target, "{}");
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> withResponseColumns(row, columns)).toList();
    }

    private static Map<String, Object> withResponseColumns(Map<String, Object> row, String... columns) {
        Map<String, Object> ordered = new LinkedHashMap<>();
        for (String column : columns) {
            ordered.put(column, row.get(column));
        }
        return ordered;
    }
}
