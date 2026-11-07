package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AgentStrategyBindingMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/agents/{agentId}/strategies")
public class AgentStrategyBindingController {
    public record BindRequest(String strategyId, String version, String orsId, String processKey) {
    }

    private static final String[] BINDING_COLUMNS = {
        "binding_id", "agent_id", "ors_id", "strategy_id", "strategy_name",
        "strategy_version", "status", "process_key", "created_at", "updated_at"
    };

    private final AgentStrategyBindingMapper mapper;

    public AgentStrategyBindingController(AgentStrategyBindingMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping
    public List<Map<String, Object>> list(@PathVariable String agentId) {
        return withResponseColumns(mapper.list(agentId), BINDING_COLUMNS);
    }

    @PostMapping
    public Map<String, Object> bind(@PathVariable String agentId, @RequestBody BindRequest request) {
        if (request.strategyId() == null || request.orsId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId and orsId are required");
        }
        String owner = mapper.findBindingAgent(request.strategyId());
        if (owner != null && !owner.equals(agentId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "strategy already bound to agent " + owner + ": " + request.strategyId());
        }
        Integer orsMatch = mapper.countOrs(request.orsId(), agentId);
        if (orsMatch == null || orsMatch == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ORS does not belong to agent: " + request.orsId());
        }
        mapper.bind(agentId, request.orsId(), request.strategyId(),
            request.version() == null ? "v0.1.0" : request.version(),
            request.processKey() == null ? "" : request.processKey());
        return Map.of("agentId", agentId, "strategyId", request.strategyId(), "bound", true);
    }

    @DeleteMapping("/{strategyId}")
    public Map<String, Object> unbind(@PathVariable String agentId, @PathVariable String strategyId) {
        int removed = mapper.unbind(agentId, strategyId);
        if (removed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "binding not found");
        }
        return Map.of("agentId", agentId, "strategyId", strategyId, "unbound", true);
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
