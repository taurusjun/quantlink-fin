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
 * Phase 0 execution-domain read model. It exposes ownership and routing
 * metadata without changing the existing order path.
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
        List<Map<String, Object>> bindings = jdbc.queryForList("""
            SELECT b.binding_id, b.agent_id, b.venue_id, v.name AS venue_name,
                   b.account_id, a.name AS account_name, b.adapter_kind, b.process_key,
                   b.status, b.lease_epoch, b.order_stream, b.cancel_stream,
                   b.update_stream, b.trade_stream, b.md_stream,
                   b.activated_at, b.updated_at
            FROM agent_account_bindings b
            LEFT JOIN venue_configs v ON v.id = b.venue_id
            LEFT JOIN accounts a ON a.id = b.account_id
            ORDER BY b.binding_id
            """);
        List<Map<String, Object>> leases = jdbc.queryForList("""
            SELECT lease_id, resource_type, resource_id, agent_id, binding_id,
                   fencing_token, status, acquired_at, expires_at, heartbeat_at
            FROM agent_leases ORDER BY acquired_at DESC
            """);
        List<Map<String, Object>> routes = jdbc.queryForList("""
            SELECT route_id, account_id, venue_id, binding_id, agent_id, fencing_token,
                   aeron_channel, order_stream, cancel_stream, update_stream,
                   trade_stream, status, valid_from, valid_to
            FROM order_routes ORDER BY route_id
            """);
        List<Map<String, Object>> deployments = jdbc.queryForList("""
            SELECT d.deployment_id, d.strategy_id, s.name AS strategy_name,
                   d.strategy_version, d.target_binding_id, d.target_agent_id,
                   d.account_id, d.generation, d.desired_state, d.actual_state,
                   d.status, d.ack_at, d.error, d.created_at, d.updated_at
            FROM strategy_deployments d
            LEFT JOIN strategies s ON s.id = d.strategy_id
            ORDER BY d.deployment_id DESC
            """);

        Map<String, Object> invariants = new LinkedHashMap<>();
        Integer duplicateLeases = jdbc.queryForObject("""
            SELECT count(*) FROM (
                SELECT resource_type, resource_id FROM agent_leases
                WHERE status = 'ACTIVE'
                GROUP BY resource_type, resource_id HAVING count(*) > 1
            ) t
            """, Integer.class);
        Integer duplicateStreams = jdbc.queryForObject("""
            SELECT count(*) FROM (
                SELECT order_stream FROM order_routes WHERE status = 'ACTIVE'
                GROUP BY order_stream HAVING count(*) > 1
            ) t
            """, Integer.class);
        invariants.put("duplicateActiveLeases", duplicateLeases == null ? 0 : duplicateLeases);
        invariants.put("duplicateActiveOrderStreams", duplicateStreams == null ? 0 : duplicateStreams);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", Instant.now().toString());
        out.put("phase", "READ_ONLY_TOPOLOGY");
        out.put("agents", agents);
        out.put("bindings", bindings);
        out.put("leases", leases);
        out.put("routes", routes);
        out.put("deployments", deployments);
        out.put("invariants", invariants);
        return out;
    }

    @GetMapping("/agents")
    public List<Map<String, Object>> agents() {
        return jdbc.queryForList("""
            SELECT agent_id, display_name, hostname, status, last_heartbeat, agent_version
            FROM runtime_agents ORDER BY agent_id
            """);
    }
}
