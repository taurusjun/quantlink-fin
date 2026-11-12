package com.quantlink.fin.control.api;

import com.quantlink.fin.control.config.RequestIdFilter;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.IndicatorMapper;
import org.slf4j.MDC;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/legacy-indicators")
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
        "unit", "color", "version", "warning_threshold", "critical_threshold", "enabled",
        "value", "status", "message", "value_ts", "value_version"
    };
    private static final String[] HISTORY_COLUMNS = {
        "ts", "version", "value", "status", "message"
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

    @GetMapping("/{id}/versions")
    public List<Map<String, Object>> versions(@PathVariable String id) {
        return mapper.listVersions(id);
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
    @Transactional
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody IndicatorRequest request,
                                      Principal principal) {
        Map<String, Object> existing = mapper.findById(id);
        if (existing == null) {
            throw new IllegalArgumentException("unknown indicator: " + id);
        }
        if (Boolean.FALSE.equals(request.enabled())
            && existing.get("strategy_id") != null
            && !String.valueOf(existing.get("strategy_id")).isBlank()) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "indicator is referenced by a strategy; unbind before disabling");
        }
        boolean definitionChanged = changed(existing, "name", request.name())
            || changed(existing, "indicator_type", request.indicatorType())
            || changed(existing, "symbol", request.symbol())
            || changed(existing, "strategy_id", request.strategyId())
            || changed(existing, "timeframe", request.timeframe())
            || changed(existing, "params_json", request.paramsJson());
        if (definitionChanged) {
            String actor = principal == null ? "system" : principal.getName();
            mapper.archiveCurrent(id, actor);
            mapper.bumpVersion(id);
        }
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
        Map<String, Object> after = mapper.findById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("updated", updated);
        out.put("version", after == null ? null : after.get("version"));
        return out;
    }

    private static boolean changed(Map<String, Object> existing, String key, Object requested) {
        if (requested == null) return false;
        Object current = existing.get(key);
        if (current == null) return !String.valueOf(requested).isBlank();
        return !String.valueOf(current).equals(String.valueOf(requested));
    }

    @PostMapping("/{id}/values")
    public Map<String, Object> value(@PathVariable String id, @RequestBody ValueRequest request) {
        mapper.insertValue(id, request.value(),
            request.status() == null ? "OK" : request.status(),
            request.message() == null ? "" : request.message());
        return Map.of("id", id, "accepted", true);
    }

    private void audit(Principal principal, String action, String target) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        auditMapper.insertWithRequest(principal == null ? "anonymous" : principal.getName(),
            action, target, "{}", requestId == null || requestId.isBlank() ? "unknown" : requestId);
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
