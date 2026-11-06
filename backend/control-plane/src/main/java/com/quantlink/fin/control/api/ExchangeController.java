package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/exchanges")
public class ExchangeController {
    public record VenueRequest(
        String id,
        String name,
        String venueType,
        Boolean enabled,
        String frontAddress,
        String mdAddress,
        String brokerId,
        String investorId,
        Integer sortOrder
    ) {
    }

    private final JdbcTemplate jdbc;
    private final ManualOrderPublisher publisher;

    public ExchangeController(JdbcTemplate jdbc, ManualOrderPublisher publisher) {
        this.jdbc = jdbc;
        this.publisher = publisher;
    }

    @GetMapping
    public List<Map<String, Object>> venues() {
        return jdbc.queryForList("""
            SELECT id, name, venue_type, enabled, front_address, md_address,
                   broker_id, investor_id, sort_order
            FROM venue_configs
            ORDER BY sort_order, id
            """).stream().map(row -> {
            String type = String.valueOf(row.get("venue_type"));
            boolean configured = Boolean.TRUE.equals(row.get("enabled"));
            boolean ready = configured && (!"CTP".equals(type) || publisher.connected());
            String detail;
            if (!configured) {
                detail = "已在品种配置中停用";
            } else if ("SIM".equals(type)) {
                detail = "进程内模拟交易所，仅开发/测试";
            } else if (!publisher.connected()) {
                detail = "C++ CTP Adapter 未连接";
            } else {
                detail = "C++ CTP Adapter → " + row.get("front_address");
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", row.get("id"));
            result.put("name", row.get("name"));
            result.put("type", type);
            result.put("enabled", ready);
            result.put("configured", configured);
            result.put("detail", detail);
            result.put("frontAddress", row.get("front_address"));
            result.put("mdAddress", row.get("md_address"));
            result.put("brokerId", row.get("broker_id"));
            result.put("investorId", row.get("investor_id"));
            result.put("sortOrder", row.get("sort_order"));
            return result;
        }).toList();
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody VenueRequest request) {
        String id = requireId(request.id());
        String type = normalizeType(request.venueType());
        try {
            jdbc.update("""
                INSERT INTO venue_configs
                    (id, name, venue_type, enabled, front_address, md_address,
                     broker_id, investor_id, sort_order)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, value(request.name(), id), type,
                request.enabled() == null || request.enabled(),
                value(request.frontAddress(), ""), value(request.mdAddress(), ""),
                value(request.brokerId(), ""), value(request.investorId(), ""),
                request.sortOrder() == null ? 100 : request.sortOrder());
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "venue already exists: " + id);
        }
        return Map.of("id", id, "created", true);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable String id, @RequestBody VenueRequest request) {
        int updated = jdbc.update("""
            UPDATE venue_configs SET
                name = COALESCE(?, name),
                venue_type = COALESCE(?, venue_type),
                enabled = COALESCE(?, enabled),
                front_address = COALESCE(?, front_address),
                md_address = COALESCE(?, md_address),
                broker_id = COALESCE(?, broker_id),
                investor_id = COALESCE(?, investor_id),
                sort_order = COALESCE(?, sort_order),
                updated_at = now()
            WHERE id = ?
            """, request.name(), request.venueType() == null ? null : normalizeType(request.venueType()),
            request.enabled(), request.frontAddress(), request.mdAddress(),
            request.brokerId(), request.investorId(), request.sortOrder(), id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown venue: " + id);
        }
        return Map.of("id", id, "updated", updated);
    }

    private static String requireId(String id) {
        if (id == null || id.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "venue id is required");
        }
        return id.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeType(String type) {
        String normalized = type == null ? "CTP" : type.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("SIM") && !normalized.equals("CTP")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "venueType must be SIM or CTP");
        }
        return normalized;
    }

    private static String value(String value, String fallback) {
        return value == null ? fallback : value.trim();
    }
}
