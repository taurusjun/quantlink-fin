package com.quantlink.fin.control.api;

import com.quantlink.fin.control.config.AgentTokenVerifier;
import com.quantlink.fin.control.mapper.AgentRegistrationMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/agents")
public class AgentRegistrationController {
    public record RegisterRequest(
        String agentId,
        String hostname,
        String version,
        String bootId,
        Map<String, Object> capabilities
    ) {
    }

    public record HeartbeatRequest(
        String bootId,
        Map<String, Object> load,
        List<Map<String, Object>> slots,
        Map<String, Object> ors
    ) {
    }

    private static final String[] STRATEGY_COLUMNS = {
        "strategy_id", "strategy_version", "ors_id", "status"
    };

    private final AgentRegistrationMapper mapper;
    private final AgentTokenVerifier agentToken;

    public AgentRegistrationController(AgentRegistrationMapper mapper,
                                       AgentTokenVerifier agentToken) {
        this.mapper = mapper;
        this.agentToken = agentToken;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody RegisterRequest request,
                                        HttpServletRequest http) {
        agentToken.verify(http, request.agentId());
        if (request.agentId() == null || request.agentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "agentId is required");
        }
        mapper.register(request.agentId(),
            request.hostname() == null ? "" : request.hostname(),
            request.version() == null ? "0.1.0" : request.version(),
            request.bootId());
        return Map.of("agentId", request.agentId(), "registered", true,
            "serverTime", Instant.now().toString());
    }

    @PostMapping("/{agentId}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String agentId,
                                         @RequestBody HeartbeatRequest request,
                                         HttpServletRequest http) {
        agentToken.verify(http, agentId);
        int updated = mapper.heartbeat(agentId, request.bootId(), toJson(request.load()));
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown agent: " + agentId);
        }
        updateOrsStatus(agentId, request.ors());
        List<Map<String, Object>> strategies = withResponseColumns(
            mapper.listStrategyBindings(agentId), STRATEGY_COLUMNS);
        return Map.of(
            "agentId", agentId,
            "serverTime", Instant.now().toString(),
            "actions", List.of(),
            "strategies", strategies,
            "revokedLeases", List.of()
        );
    }

    private void updateOrsStatus(String agentId, Map<String, Object> ors) {
        if (ors == null || ors.isEmpty()) {
            return;
        }
        Object orsIdValue = ors.get("orsId");
        if (orsIdValue == null || String.valueOf(orsIdValue).isBlank()) {
            return;
        }
        String raw = String.valueOf(ors.getOrDefault("status", "STOPPED")).toUpperCase();
        String status = switch (raw) {
            case "UP", "RUNNING" -> "RUNNING";
            case "DOWN", "ERROR", "NOT_CONFIGURED" -> "ERROR";
            case "HALTED" -> "HALTED";
            default -> "STOPPED";
        };
        long pid = 0;
        Object pidValue = ors.get("pid");
        if (pidValue instanceof Number number) {
            pid = number.longValue();
        } else if (pidValue != null) {
            try {
                pid = Long.parseLong(String.valueOf(pidValue));
            } catch (NumberFormatException ignored) {
                pid = 0;
            }
        }
        String startedAt = String.valueOf(ors.getOrDefault("startedAt", ""));
        String error = String.valueOf(ors.getOrDefault("error", ""));
        String loginStatus = "true".equalsIgnoreCase(String.valueOf(ors.getOrDefault("loginStatus", "false")))
            ? "LOGGED_IN" : "NOT_LOGGED_IN";
        String loginAt = String.valueOf(ors.getOrDefault("loginAt", ""));
        mapper.updateOrsStatus(status, pid, error, startedAt, loginStatus, loginAt,
            String.valueOf(orsIdValue), agentId);
    }

    private static String toJson(Map<String, Object> value) {
        if (value == null || value.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : value.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(entry.getKey().replace("\"", "\\\"")).append("\":");
            Object v = entry.getValue();
            if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append('"').append(String.valueOf(v).replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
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
}
