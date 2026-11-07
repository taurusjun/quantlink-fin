package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/agents/{agentId}/strategies")
public class AgentStrategyBindingController {
    public record BindRequest(String strategyId, String version, String orsId, String processKey) {
    }

    private final JdbcTemplate jdbc;

    public AgentStrategyBindingController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public List<Map<String, Object>> list(@PathVariable String agentId) {
        return jdbc.queryForList("""
            SELECT b.binding_id, b.agent_id, b.ors_id, b.strategy_id,
                   s.name AS strategy_name, b.strategy_version, b.status,
                   b.process_key, b.created_at, b.updated_at
            FROM agent_strategy_bindings b
            LEFT JOIN strategies s ON s.id = b.strategy_id
            WHERE b.agent_id = ?
            ORDER BY b.strategy_id
            """, agentId);
    }

    @PostMapping
    public Map<String, Object> bind(@PathVariable String agentId, @RequestBody BindRequest request) {
        if (request.strategyId() == null || request.orsId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId and orsId are required");
        }
        Integer orsMatch = jdbc.queryForObject("""
            SELECT count(*) FROM ors_instances WHERE ors_id = ? AND agent_id = ?
            """, Integer.class, request.orsId(), agentId);
        if (orsMatch == null || orsMatch == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ORS does not belong to agent: " + request.orsId());
        }
        jdbc.update("""
            INSERT INTO agent_strategy_bindings
                (agent_id, ors_id, strategy_id, strategy_version, status, process_key)
            VALUES (?, ?, ?, ?, 'ACTIVE', ?)
            ON CONFLICT (agent_id, strategy_id) DO UPDATE SET
                ors_id = EXCLUDED.ors_id,
                strategy_version = EXCLUDED.strategy_version,
                status = 'ACTIVE',
                process_key = EXCLUDED.process_key,
                updated_at = now()
            """, agentId, request.orsId(), request.strategyId(),
            request.version() == null ? "v0.1.0" : request.version(),
            request.processKey() == null ? "" : request.processKey());
        return Map.of("agentId", agentId, "strategyId", request.strategyId(), "bound", true);
    }

    @DeleteMapping("/{strategyId}")
    public Map<String, Object> unbind(@PathVariable String agentId, @PathVariable String strategyId) {
        int removed = jdbc.update("""
            DELETE FROM agent_strategy_bindings WHERE agent_id = ? AND strategy_id = ?
            """, agentId, strategyId);
        if (removed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "binding not found");
        }
        return Map.of("agentId", agentId, "strategyId", strategyId, "unbound", true);
    }
}
