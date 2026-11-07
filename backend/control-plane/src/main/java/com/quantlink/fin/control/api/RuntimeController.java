package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.RuntimeMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/runtime")
public class RuntimeController {
    public record HeartbeatRequest(
        String strategyId,
        String version,
        String status,
        Integer pid
    ) {
    }

    private static final String[] INSTANCE_COLUMNS = {
        "instance_id", "strategy_id", "actual_version", "status", "pid",
        "last_heartbeat", "updated_at"
    };

    private final RuntimeMapper mapper;
    private final AuditMapper auditMapper;

    public RuntimeController(RuntimeMapper mapper, AuditMapper auditMapper) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
    }

    @GetMapping("/instances")
    public List<Map<String, Object>> instances() {
        return withResponseColumns(mapper.listInstances(), INSTANCE_COLUMNS);
    }

    @Scheduled(fixedDelay = 30_000)
    public void markStaleInstances() {
        mapper.markStaleInstancesDown();
        mapper.markStaleAgentsOffline();
        // ORS is a child of the agent: if the agent is not online, its CTP
        // process cannot be running. SimLocal is in-process in the control plane.
        mapper.stopOrsForOfflineAgents();
    }

    @PostMapping("/instances/{id}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String id,
                                         @RequestBody HeartbeatRequest request,
                                         Principal principal) {
        String status = request.status() == null ? "UP" : request.status();
        mapper.upsertInstance(id, request.strategyId(), request.version(), status, request.pid());
        auditMapper.insert(principal == null ? "runtime-agent" : principal.getName(),
            "RUNTIME_HEARTBEAT", id, "{\"status\":\"" + status + "\"}");
        return Map.of("instanceId", id, "status", status);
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
