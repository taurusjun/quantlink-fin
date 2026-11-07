package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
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

    private final JdbcTemplate jdbc;

    public AgentRegistrationController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody RegisterRequest request) {
        if (request.agentId() == null || request.agentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "agentId is required");
        }
        jdbc.update("""
            INSERT INTO runtime_agents
                (agent_id, display_name, hostname, endpoint, agent_version,
                 capabilities, status, boot_id, last_heartbeat, load_json, updated_at)
            VALUES (?, ?, ?, '', ?, ?::jsonb, 'ONLINE', ?::uuid, now(), '{}'::jsonb, now())
            ON CONFLICT (agent_id) DO UPDATE SET
                hostname = EXCLUDED.hostname,
                agent_version = EXCLUDED.agent_version,
                capabilities = EXCLUDED.capabilities,
                status = 'ONLINE',
                boot_id = EXCLUDED.boot_id,
                last_heartbeat = now(),
                updated_at = now()
            """, request.agentId(), request.agentId(),
            request.hostname() == null ? "" : request.hostname(),
            request.version() == null ? "0.1.0" : request.version(),
            "{}", request.bootId());
        return Map.of("agentId", request.agentId(), "registered", true,
            "serverTime", Instant.now().toString());
    }

    @PostMapping("/{agentId}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String agentId,
                                         @RequestBody HeartbeatRequest request) {
        int updated = jdbc.update("""
            UPDATE runtime_agents
            SET status = 'ONLINE', last_heartbeat = now(),
                boot_id = COALESCE(?::uuid, boot_id),
                load_json = ?::jsonb, updated_at = now()
            WHERE agent_id = ?
            """, request.bootId(), toJson(request.load()), agentId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown agent: " + agentId);
        }
        updateOrsStatus(agentId, request.ors());
        List<Map<String, Object>> strategies = jdbc.queryForList("""
            SELECT strategy_id, strategy_version, ors_id, status
            FROM agent_strategy_bindings WHERE agent_id = ?
            ORDER BY strategy_id
            """, agentId);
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
        jdbc.update("""
            UPDATE ors_instances
            SET status = ?, pid = ?, error = ?,
                started_at = CASE WHEN ? = '' THEN NULL ELSE ?::timestamptz END,
                last_heartbeat = now(), updated_at = now()
            WHERE ors_id = ? AND agent_id = ?
            """, status, pid, error, startedAt, startedAt,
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
}
