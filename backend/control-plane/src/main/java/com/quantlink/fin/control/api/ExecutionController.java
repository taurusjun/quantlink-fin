package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Simplified execution model: one ORS instance = one venue = one account.
 * A runtime agent hosts at most one active ORS instance.
 */
@RestController
@RequestMapping("/api/v1/execution")
public class ExecutionController {
    private final JdbcTemplate jdbc;

    public ExecutionController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/topology")
    public Map<String, Object> topology() {
        List<Map<String, Object>> agents = jdbc.queryForList("""
            SELECT agent_id, display_name, hostname, endpoint, agent_version, status,
                   boot_id, last_heartbeat, load_json::text AS load_json,
                   capabilities::text AS capabilities
            FROM runtime_agents ORDER BY agent_id
            """);
        List<Map<String, Object>> orsInstances = jdbc.queryForList("""
            SELECT o.ors_id, o.agent_id, o.venue_id, v.name AS venue_name,
                   o.account_id, a.name AS account_name, o.adapter_kind, o.process_key,
                   o.status, o.fencing_token, o.order_stream, o.cancel_stream,
                   o.update_stream, o.trade_stream, o.md_stream,
                   o.last_heartbeat, o.updated_at
            FROM ors_instances o
            LEFT JOIN venue_configs v ON v.id = o.venue_id
            LEFT JOIN accounts a ON a.id = o.account_id
            ORDER BY o.ors_id
            """);
        List<Map<String, Object>> deployments = jdbc.queryForList("""
            SELECT d.deployment_id, d.strategy_id, s.name AS strategy_name,
                   d.strategy_version, d.target_ors_id, d.target_agent_id,
                   d.account_id, d.generation, d.desired_state, d.actual_state,
                   d.status, d.ack_at, d.error, d.created_at, d.updated_at
            FROM strategy_deployments d
            LEFT JOIN strategies s ON s.id = d.strategy_id
            ORDER BY d.deployment_id DESC
            """);

        Map<String, Object> invariants = new LinkedHashMap<>();
        invariants.put("duplicateActiveAccounts", count("""
            SELECT count(*) FROM (
                SELECT account_id FROM ors_instances
                WHERE status IN ('STARTING','ACTIVE','DRAINING')
                GROUP BY account_id HAVING count(*) > 1
            ) t
            """));
        invariants.put("duplicateActiveAgents", count("""
            SELECT count(*) FROM (
                SELECT agent_id FROM ors_instances
                WHERE status IN ('STARTING','ACTIVE','DRAINING')
                GROUP BY agent_id HAVING count(*) > 1
            ) t
            """));
        invariants.put("duplicateActiveOrderStreams", count("""
            SELECT count(*) FROM (
                SELECT order_stream FROM ors_instances
                WHERE status IN ('STARTING','ACTIVE','DRAINING') AND order_stream > 0
                GROUP BY order_stream HAVING count(*) > 1
            ) t
            """));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", Instant.now().toString());
        out.put("phase", "ORS_SIMPLIFIED_MODEL");
        out.put("agents", agents);
        out.put("orsInstances", orsInstances);
        out.put("deployments", deployments);
        out.put("invariants", invariants);
        return out;
    }

    private int count(String sql) {
        Integer value = jdbc.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }

    @GetMapping("/contexts")
    public List<Map<String, Object>> contexts() {
        return jdbc.queryForList("""
            SELECT o.ors_id, o.account_id, a.name AS account_name, o.venue_id,
                   v.name AS venue_name, o.agent_id, o.status, o.fencing_token,
                   o.order_stream, o.cancel_stream, o.update_stream, o.trade_stream
            FROM ors_instances o
            LEFT JOIN accounts a ON a.id = o.account_id
            LEFT JOIN venue_configs v ON v.id = o.venue_id
            WHERE o.status IN ('STARTING', 'ACTIVE')
            ORDER BY o.account_id, o.ors_id
            """);
    }

    @GetMapping("/agents")
    public List<Map<String, Object>> agents() {
        return jdbc.queryForList("""
            SELECT agent_id, display_name, hostname, status, last_heartbeat, agent_version
            FROM runtime_agents ORDER BY agent_id
            """);
    }
}
