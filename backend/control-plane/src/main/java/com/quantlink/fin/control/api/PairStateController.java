package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy/pair-state")
public class PairStateController {
    private final JdbcTemplate jdbc;
    private final MarketDataBroadcaster broadcaster;

    public PairStateController(JdbcTemplate jdbc, MarketDataBroadcaster broadcaster) {
        this.jdbc = jdbc;
        this.broadcaster = broadcaster;
    }

    @PostMapping
    public Map<String, Object> update(@RequestBody Map<String, Object> state) {
        Object strategyId = state.get("strategyId");
        Object orsId = state.get("orsId");
        if (strategyId == null || orsId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId and orsId are required");
        }
        try {
            jdbc.update("""
                INSERT INTO pair_state (strategy_id, ors_id, state_json, updated_at)
                VALUES (?, ?, ?::jsonb, now())
                ON CONFLICT (strategy_id) DO UPDATE SET
                    ors_id = EXCLUDED.ors_id,
                    state_json = EXCLUDED.state_json,
                    updated_at = now()
                """, String.valueOf(strategyId), String.valueOf(orsId),
                toJson(state));
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\""
            + String.valueOf(strategyId).replace("\"", "\\\"")
            + "\",\"reason\":\"pair-state\"}");
        return Map.of("updated", true, "strategyId", strategyId);
    }

    @GetMapping("/{strategyId}")
    public Map<String, Object> get(@PathVariable String strategyId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT strategy_id, ors_id, state_json::text AS state_json, updated_at
            FROM pair_state WHERE strategy_id = ?
            """, strategyId);
        if (rows.isEmpty()) {
            return Map.of("strategyId", strategyId, "stateJson", "{}", "updatedAt", "");
        }
        return rows.get(0);
    }

    private static String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(entry.getKey().replace("\"", "\\\"")).append("\":");
            Object value = entry.getValue();
            if (value == null) {
                sb.append("null");
            } else if (value instanceof Number || value instanceof Boolean) {
                sb.append(value);
            } else {
                sb.append('"').append(String.valueOf(value)
                    .replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            }
        }
        return sb.append('}').toString();
    }

}
