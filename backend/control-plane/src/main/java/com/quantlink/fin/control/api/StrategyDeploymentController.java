package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

/**
 * A strategy deployment is the placement of a strategy on one agent/ORS.
 * Creating it makes the strategy INACTIVE. Activating it makes it ACTIVE and
 * asks the agent to start the process; deactivating returns it to INACTIVE.
 * A strategy with no deployment is UNDEPLOYED (derived, not stored).
 */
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

    @GetMapping("/agent")
    public List<Map<String, Object>> forAgent(@RequestParam String agentId) {
        return jdbc.queryForList("""
            SELECT deployment_id, strategy_id, strategy_version, generation,
                   target_ors_id, status, actual_state, desired_state
            FROM strategy_deployments
            WHERE target_agent_id = ? AND status IN ('INACTIVE', 'ACTIVE', 'FAILED')
            ORDER BY deployment_id
            """, agentId);
    }

    @GetMapping("/state")
    public Map<String, Object> state(@RequestParam String strategyId,
                                     @RequestParam String orsId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT deployment_id, strategy_id, strategy_version, generation,
                   status, actual_state, target_ors_id
            FROM strategy_deployments
            WHERE strategy_id = ? AND target_ors_id = ?
            ORDER BY deployment_id DESC LIMIT 1
            """, strategyId, orsId);
        if (rows.isEmpty()) {
            return Map.of("strategyId", strategyId, "orsId", orsId,
                "status", "UNDEPLOYED", "deploymentId", 0, "generation", 0);
        }
        Map<String, Object> row = rows.get(0);
        return Map.of(
            "strategyId", strategyId,
            "orsId", orsId,
            "status", row.get("status"),
            "actualState", row.get("actual_state"),
            "deploymentId", row.get("deployment_id"),
            "generation", row.get("generation")
        );
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest request, Principal principal) {
        if (request.strategyId() == null || request.orsId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "strategyId and orsId are required");
        }
        List<Map<String, Object>> ors = jdbc.queryForList("""
            SELECT ors_id, agent_id, account_id FROM ors_instances
            WHERE ors_id = ? AND status = 'RUNNING'
            """, request.orsId());
        if (ors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ORS is not RUNNING: " + request.orsId());
        }
        String agentId = String.valueOf(ors.get(0).get("agent_id"));
        String accountId = String.valueOf(ors.get(0).get("account_id"));
        String version = request.version() == null ? "v0.1.0" : request.version();

        Integer bound = jdbc.queryForObject("""
            SELECT count(*) FROM agent_strategy_bindings
            WHERE agent_id = ? AND ors_id = ? AND strategy_id = ?
            """, Integer.class, agentId, request.orsId(), request.strategyId());
        if (bound == null || bound == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy is not bound to agent/ORS: " + request.strategyId());
        }

        List<Map<String, Object>> existing = jdbc.queryForList("""
            SELECT deployment_id, generation FROM strategy_deployments
            WHERE strategy_id = ? AND account_id = ?
            """, request.strategyId(), accountId);
        if (existing.isEmpty()) {
            Long id = jdbc.queryForObject("""
                INSERT INTO strategy_deployments
                    (strategy_id, strategy_version, target_agent_id, account_id,
                     generation, desired_state, actual_state, status,
                     error, requested_by, target_ors_id)
                VALUES (?, ?, ?, ?, 1, 'STOPPED', 'STOPPED', 'INACTIVE', '',
                        ?, ?)
                RETURNING deployment_id
                """, Long.class, request.strategyId(), version, agentId, accountId,
                principal == null ? "system" : principal.getName(), request.orsId());
            return Map.of("deploymentId", id, "generation", 1,
                "status", "INACTIVE", "orsId", request.orsId());
        }
        long id = ((Number) existing.get(0).get("deployment_id")).longValue();
        long generation = ((Number) existing.get(0).get("generation")).longValue() + 1;
        jdbc.update("""
            UPDATE strategy_deployments
            SET strategy_version = ?, target_agent_id = ?, target_ors_id = ?,
                account_id = ?, generation = ?, desired_state = 'STOPPED',
                actual_state = 'STOPPED', status = 'INACTIVE', error = '',
                requested_by = ?, updated_at = now()
            WHERE deployment_id = ?
            """, version, agentId, request.orsId(), accountId, generation,
            principal == null ? "system" : principal.getName(), id);
        return Map.of("deploymentId", id, "generation", generation,
            "status", "INACTIVE", "orsId", request.orsId());
    }

    @PostMapping("/{id}/activate")
    public Map<String, Object> activate(@PathVariable long id, Principal principal) {
        int updated = jdbc.update("""
            UPDATE strategy_deployments
            SET status = 'ACTIVE', desired_state = 'RUNNING', actual_state = 'UNKNOWN',
                generation = generation + 1, error = '', requested_by = ?, updated_at = now()
            WHERE deployment_id = ?
            """, principal == null ? "system" : principal.getName(), id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        jdbc.update("""
            UPDATE strategies SET status = 'ACTIVE'
            WHERE id = (SELECT strategy_id FROM strategy_deployments WHERE deployment_id = ?)
            """, id);
        return Map.of("deploymentId", id, "status", "ACTIVE");
    }

    @PostMapping("/{id}/deactivate")
    public Map<String, Object> deactivate(@PathVariable long id, Principal principal) {
        int updated = jdbc.update("""
            UPDATE strategy_deployments
            SET status = 'INACTIVE', desired_state = 'STOPPED', actual_state = 'UNKNOWN',
                generation = generation + 1, error = '', requested_by = ?, updated_at = now()
            WHERE deployment_id = ?
            """, principal == null ? "system" : principal.getName(), id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        jdbc.update("""
            UPDATE strategies s SET status = 'PAUSED'
            WHERE s.id = (SELECT strategy_id FROM strategy_deployments WHERE deployment_id = ?)
              AND NOT EXISTS (
                  SELECT 1 FROM strategy_deployments d
                  WHERE d.strategy_id = s.id AND d.status = 'ACTIVE'
              )
            """, id);
        return Map.of("deploymentId", id, "status", "INACTIVE");
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, @RequestBody AckRequest request) {
        String actual = request.actualState() == null ? "UNKNOWN" : request.actualState();
        String forcedStatus = "FAILED".equalsIgnoreCase(actual) ? "FAILED"
            : "STOPPED".equalsIgnoreCase(actual) ? "INACTIVE" : null;
        int updated = jdbc.update("""
            UPDATE strategy_deployments
            SET actual_state = ?, status = COALESCE(?, status),
                error = ?, ack_at = now(), updated_at = now()
            WHERE deployment_id = ? AND generation = ?
            """, actual, forcedStatus, request.error() == null ? "" : request.error(),
            id, request.generation());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "stale generation or unknown deployment");
        }
        return Map.of("deploymentId", id, "acknowledged", true);
    }
}
