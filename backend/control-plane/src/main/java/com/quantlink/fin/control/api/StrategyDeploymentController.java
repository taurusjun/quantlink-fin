package com.quantlink.fin.control.api;

import com.quantlink.fin.control.config.AgentTokenVerifier;
import com.quantlink.fin.control.mapper.StrategyDeploymentMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.LinkedHashMap;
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

    private static final String[] DEPLOYMENT_COLUMNS = {
        "deployment_id", "strategy_id", "strategy_name", "strategy_version",
        "target_ors_id", "target_agent_id", "account_id", "generation",
        "desired_state", "actual_state", "status", "ack_at", "error",
        "requested_by", "created_at", "updated_at"
    };
    private static final String[] AGENT_DEPLOYMENT_COLUMNS = {
        "deployment_id", "strategy_id", "strategy_version", "generation",
        "target_ors_id", "status", "actual_state", "desired_state"
    };

    private final StrategyDeploymentMapper mapper;
    private final AgentTokenVerifier agentToken;

    public StrategyDeploymentController(StrategyDeploymentMapper mapper,
                                        AgentTokenVerifier agentToken) {
        this.mapper = mapper;
        this.agentToken = agentToken;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return withResponseColumns(mapper.list(), DEPLOYMENT_COLUMNS);
    }

    @GetMapping("/agent")
    public List<Map<String, Object>> forAgent(@RequestParam String agentId,
                                               HttpServletRequest http) {
        agentToken.verify(http);
        return withResponseColumns(mapper.forAgent(agentId), AGENT_DEPLOYMENT_COLUMNS);
    }

    @GetMapping("/state")
    public Map<String, Object> state(@RequestParam String strategyId,
                                     @RequestParam String orsId) {
        List<Map<String, Object>> rows = mapper.findState(strategyId, orsId);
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
        Map<String, Object> ors = mapper.findRunningOrs(request.orsId());
        if (ors == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ORS is not RUNNING: " + request.orsId());
        }
        String agentId = String.valueOf(ors.get("agent_id"));
        String accountId = String.valueOf(ors.get("account_id"));
        String version = request.version() == null ? "v0.1.0" : request.version();

        Integer bound = mapper.countBindings(agentId, request.orsId(), request.strategyId());
        if (bound == null || bound == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy is not bound to agent/ORS: " + request.strategyId());
        }

        List<Map<String, Object>> existing = mapper.findExisting(request.strategyId(), accountId);
        if (existing.isEmpty()) {
            Long id = mapper.insert(request.strategyId(), version, agentId, accountId,
                principal == null ? "system" : principal.getName(), request.orsId());
            return Map.of("deploymentId", id, "generation", 1,
                "status", "INACTIVE", "orsId", request.orsId());
        }
        long id = ((Number) existing.get(0).get("deployment_id")).longValue();
        long generation = ((Number) existing.get(0).get("generation")).longValue() + 1;
        mapper.updateExisting(version, agentId, request.orsId(), accountId, generation,
            principal == null ? "system" : principal.getName(), id);
        return Map.of("deploymentId", id, "generation", generation,
            "status", "INACTIVE", "orsId", request.orsId());
    }

    @PostMapping("/{id}/activate")
    public Map<String, Object> activate(@PathVariable long id, Principal principal) {
        int updated = mapper.activate(id, principal == null ? "system" : principal.getName());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        mapper.markStrategyActive(id);
        return Map.of("deploymentId", id, "status", "ACTIVE");
    }

    @PostMapping("/{id}/deactivate")
    public Map<String, Object> deactivate(@PathVariable long id, Principal principal) {
        int updated = mapper.deactivate(id, principal == null ? "system" : principal.getName());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        mapper.pauseStrategyIfNoActiveDeployments(id);
        return Map.of("deploymentId", id, "status", "INACTIVE");
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, @RequestBody AckRequest request,
                                   HttpServletRequest http) {
        agentToken.verify(http);
        String actual = request.actualState() == null ? "UNKNOWN" : request.actualState();
        String forcedStatus = "FAILED".equalsIgnoreCase(actual) ? "FAILED"
            : "STOPPED".equalsIgnoreCase(actual) ? "INACTIVE" : null;
        int updated = mapper.ack(actual, forcedStatus,
            request.error() == null ? "" : request.error(), id, request.generation());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "stale generation or unknown deployment");
        }
        return Map.of("deploymentId", id, "acknowledged", true);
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
