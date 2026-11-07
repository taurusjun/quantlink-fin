package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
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

    private final JdbcTemplate jdbc;

    public RuntimeController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/instances")
    public List<Map<String, Object>> instances() {
        return jdbc.queryForList("""
            SELECT instance_id, strategy_id, actual_version, status, pid,
                   last_heartbeat, updated_at
            FROM runtime_instances ORDER BY instance_id
            """);
    }

    @Scheduled(fixedDelay = 30_000)
    public void markStaleInstances() {
        jdbc.update("""
            UPDATE runtime_instances
            SET status = 'DOWN', updated_at = now()
            WHERE status = 'UP' AND last_heartbeat < now() - interval '30 seconds'
            """);
        jdbc.update("""
            UPDATE runtime_agents
            SET status = 'OFFLINE', updated_at = now()
            WHERE status = 'ONLINE' AND last_heartbeat < now() - interval '30 seconds'
            """);
        // ORS is a child of the agent: if the agent is not online, its CTP
        // process cannot be running. SimLocal is in-process in the control plane.
        jdbc.update("""
            UPDATE ors_instances o
            SET status = 'STOPPED', pid = 0, error = 'agent offline', updated_at = now()
            WHERE o.adapter_kind <> 'SIM'
              AND o.status IN ('RUNNING', 'ERROR', 'HALTED')
              AND NOT EXISTS (
                  SELECT 1 FROM runtime_agents a
                  WHERE a.agent_id = o.agent_id
                    AND a.status = 'ONLINE'
                    AND a.last_heartbeat > now() - interval '30 seconds'
              )
            """);
    }

    @PostMapping("/instances/{id}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String id,
                                         @RequestBody HeartbeatRequest request,
                                         Principal principal) {
        jdbc.update("""
            INSERT INTO runtime_instances
                (instance_id, strategy_id, actual_version, status, pid, last_heartbeat, updated_at)
            VALUES (?, ?, ?, ?, ?, now(), now())
            ON CONFLICT (instance_id) DO UPDATE SET
                strategy_id = COALESCE(EXCLUDED.strategy_id, runtime_instances.strategy_id),
                actual_version = EXCLUDED.actual_version,
                status = EXCLUDED.status,
                pid = EXCLUDED.pid,
                last_heartbeat = now(),
                updated_at = now()
            """, id, request.strategyId(), request.version(),
            request.status() == null ? "UP" : request.status(), request.pid());
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, 'RUNTIME_HEARTBEAT', ?, ?::jsonb)
            """, principal == null ? "runtime-agent" : principal.getName(), id,
            "{\"status\":\"" + (request.status() == null ? "UP" : request.status()) + "\"}");
        return Map.of("instanceId", id, "status", request.status() == null ? "UP" : request.status());
    }
}
