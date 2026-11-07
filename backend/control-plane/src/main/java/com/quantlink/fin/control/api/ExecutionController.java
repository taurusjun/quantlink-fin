package com.quantlink.fin.control.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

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
        List<Map<String, Object>> strategyBindings = jdbc.queryForList("""
            SELECT b.binding_id, b.agent_id, b.ors_id, b.strategy_id,
                   s.name AS strategy_name, b.strategy_version, b.status,
                   b.process_key
            FROM agent_strategy_bindings b
            LEFT JOIN strategies s ON s.id = b.strategy_id
            ORDER BY b.agent_id, b.strategy_id
            """);
        List<Map<String, Object>> runtimeInstances = jdbc.queryForList("""
            SELECT instance_id, strategy_id, actual_version, status, pid,
                   last_heartbeat, updated_at
            FROM runtime_instances
            WHERE last_heartbeat > now() - interval '2 minutes'
            ORDER BY instance_id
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
        out.put("strategyBindings", strategyBindings);
        out.put("runtimeInstances", runtimeInstances);
        out.put("deployments", deployments);
        out.put("invariants", invariants);
        return out;
    }

    private int count(String sql) {
        Integer value = jdbc.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }

    private List<Map<String, Object>> requireOrs(String orsId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT ors_id, agent_id, account_id, status FROM ors_instances WHERE ors_id = ?
            """, orsId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown ORS: " + orsId);
        }
        return rows;
    }

    @PostMapping("/ors/{orsId}/activate")
    @Transactional
    public Map<String, Object> activate(@PathVariable String orsId) {
        List<Map<String, Object>> rows = requireOrs(orsId);
        String accountId = String.valueOf(rows.get(0).get("account_id"));
        String agentId = String.valueOf(rows.get(0).get("agent_id"));
        Integer accountConflict = jdbc.queryForObject("""
            SELECT count(*) FROM ors_instances
            WHERE account_id = ? AND ors_id <> ? AND status IN ('STARTING','ACTIVE','DRAINING')
            """, Integer.class, accountId, orsId);
        Integer agentConflict = jdbc.queryForObject("""
            SELECT count(*) FROM ors_instances
            WHERE agent_id = ? AND ors_id <> ? AND status IN ('STARTING','ACTIVE','DRAINING')
            """, Integer.class, agentId, orsId);
        if ((accountConflict != null && accountConflict > 0)
            || (agentConflict != null && agentConflict > 0)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "account or agent already has an active ORS");
        }
        Long token = jdbc.queryForObject("SELECT nextval('fencing_token_seq')", Long.class);
        jdbc.update("""
            UPDATE ors_instances
            SET status='ACTIVE', fencing_token=?, last_heartbeat=now(), updated_at=now()
            WHERE ors_id=?
            """, token, orsId);
        return Map.of("orsId", orsId, "status", "ACTIVE", "fencingToken", token);
    }

    @PostMapping("/ors/{orsId}/drain")
    public Map<String, Object> drain(@PathVariable String orsId) {
        requireOrs(orsId);
        jdbc.update("UPDATE ors_instances SET status='DRAINING', updated_at=now() WHERE ors_id=?", orsId);
        return Map.of("orsId", orsId, "status", "DRAINING");
    }

    @PostMapping("/ors/{orsId}/release")
    public Map<String, Object> release(@PathVariable String orsId) {
        requireOrs(orsId);
        jdbc.update("UPDATE ors_instances SET status='RELEASED', updated_at=now() WHERE ors_id=?", orsId);
        return Map.of("orsId", orsId, "status", "RELEASED");
    }

    public record PositionRow(String instrumentId, int longQty, int shortQty,
                              int todayLong, int todayShort,
                              int yesterdayLong, int yesterdayShort, double avgPrice) {
    }

    public record PositionSnapshotRequest(List<PositionRow> positions) {
    }

    @PostMapping("/ors/{orsId}/positions")
    @Transactional
    public Map<String, Object> replacePositions(@PathVariable String orsId,
                                                @RequestBody PositionSnapshotRequest request) {
        List<Map<String, Object>> rows = requireOrs(orsId);
        String accountId = String.valueOf(rows.get(0).get("account_id"));
        jdbc.update("""
            INSERT INTO position_history (account_id, ors_id, snapshot_json)
            SELECT ?, ?, COALESCE(jsonb_agg(to_jsonb(p)), '[]'::jsonb)
            FROM positions p WHERE p.account_id = ?
            """, accountId, orsId, accountId);
        jdbc.update("DELETE FROM positions WHERE account_id = ?", accountId);
        int count = 0;
        for (PositionRow position : request.positions() == null ? List.<PositionRow>of() : request.positions()) {
            jdbc.update("""
                INSERT INTO positions (account_id, instrument_id, long_qty, short_qty,
                                       today_long, today_short, yesterday_long, yesterday_short,
                                       avg_price, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                    long_qty=EXCLUDED.long_qty, short_qty=EXCLUDED.short_qty,
                    today_long=EXCLUDED.today_long, today_short=EXCLUDED.today_short,
                    yesterday_long=EXCLUDED.yesterday_long,
                    yesterday_short=EXCLUDED.yesterday_short,
                    avg_price=EXCLUDED.avg_price, updated_at=now()
                """, accountId, position.instrumentId(), position.longQty(), position.shortQty(),
                position.todayLong(), position.todayShort(),
                position.yesterdayLong(), position.yesterdayShort(), position.avgPrice());
            count++;
        }
        return Map.of("orsId", orsId, "accountId", accountId, "positions", count);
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
