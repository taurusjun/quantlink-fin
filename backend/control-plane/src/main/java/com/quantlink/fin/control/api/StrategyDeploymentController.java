package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy-deployments")
public class StrategyDeploymentController {
    public record CreateRequest(String strategyId, String version, String mode, String orsId) {
    }

    public record AckRequest(Long generation, String actualState, String error) {
    }

    private final JdbcTemplate jdbc;

    public StrategyDeploymentController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return jdbc.queryForList("""
            SELECT d.deployment_id, d.strategy_id, s.name AS strategy_name,
                   d.strategy_version, d.target_ors_id, d.target_agent_id,
                   d.account_id, d.generation, d.desired_state, d.actual_state,
                   d.status, d.ack_at, d.error, d.requested_by,
                   d.created_at, d.updated_at
            FROM strategy_deployments d
            LEFT JOIN strategies s ON s.id = d.strategy_id
            ORDER BY d.deployment_id DESC
            """);
    }

    @GetMapping("/pending")
    public List<Map<String, Object>> pending(@RequestParam String agentId) {
        return jdbc.queryForList("""
            SELECT deployment_id, strategy_id, strategy_version, generation
            FROM strategy_deployments
            WHERE target_agent_id = ? AND status IN ('PENDING','PUSHED')
            ORDER BY deployment_id
            """, agentId);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest request, Principal principal) {
        if (request.strategyId() == null || request.orsId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId and orsId are required");
        }
        List<Map<String, Object>> ors = jdbc.queryForList("""
            SELECT ors_id, agent_id, account_id FROM ors_instances
            WHERE ors_id = ? AND status IN ('STARTING','ACTIVE')
            """, request.orsId());
        if (ors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "ORS is not ACTIVE: " + request.orsId());
        }
        String agentId = String.valueOf(ors.get(0).get("agent_id"));
        String accountId = String.valueOf(ors.get(0).get("account_id"));
        String version = request.version() == null ? "v0.1.0" : request.version();
        String mode = request.mode() == null ? "SHADOW" : request.mode();

        List<Map<String, Object>> existing = jdbc.queryForList("""
            SELECT deployment_id, generation FROM strategy_deployments
            WHERE strategy_id = ? AND account_id = ?
              AND status IN ('PENDING','PUSHED','ACKED','ACTIVE')
            """, request.strategyId(), accountId);
        if (existing.isEmpty()) {
            Long id = jdbc.queryForObject("""
                INSERT INTO strategy_deployments
                    (strategy_id, strategy_version, target_binding_id, target_agent_id,
                     account_id, generation, desired_state, actual_state, status,
                     error, requested_by, target_ors_id)
                VALUES (?, ?, NULL, ?, ?, 1, 'RUNNING', 'UNKNOWN', 'PENDING', '',
                        ?, ?)
                RETURNING deployment_id
                """, Long.class, request.strategyId(), version, agentId, accountId,
                principal == null ? "system" : principal.getName(), request.orsId());
            return Map.of("deploymentId", id, "generation", 1,
                "status", "PENDING", "orsId", request.orsId());
        }
        long id = ((Number) existing.get(0).get("deployment_id")).longValue();
        long generation = ((Number) existing.get(0).get("generation")).longValue() + 1;
        jdbc.update("""
            UPDATE strategy_deployments
            SET strategy_version = ?, target_agent_id = ?, target_ors_id = ?,
                generation = ?, desired_state = 'RUNNING', actual_state = 'UNKNOWN',
                status = 'PENDING', error = '', requested_by = ?, updated_at = now()
            WHERE deployment_id = ?
            """, version, agentId, request.orsId(), generation,
            principal == null ? "system" : principal.getName(), id);
        return Map.of("deploymentId", id, "generation", generation,
            "status", "PENDING", "orsId", request.orsId());
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, @RequestBody AckRequest request) {
        int updated = jdbc.update("""
            UPDATE strategy_deployments
            SET actual_state = ?, status = ?, error = ?, ack_at = now(), updated_at = now()
            WHERE deployment_id = ? AND generation = ?
            """, request.actualState() == null ? "UNKNOWN" : request.actualState(),
            "FAILED".equalsIgnoreCase(request.actualState()) ? "FAILED" : "ACTIVE",
            request.error() == null ? "" : request.error(),
            id, request.generation());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "stale generation or unknown deployment");
        }
        return Map.of("deploymentId", id, "acknowledged", true);
    }
}
