package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.WsJson;

import com.quantlink.fin.control.mapper.PairStateMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy/pair-state")
public class PairStateController {
    private static final String[] PAIR_STATE_COLUMNS = {
        "strategy_id", "ors_id", "state_json", "updated_at"
    };

    private final PairStateMapper mapper;
    private final MarketDataBroadcaster broadcaster;

    public PairStateController(PairStateMapper mapper, MarketDataBroadcaster broadcaster) {
        this.mapper = mapper;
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
            mapper.upsertPairState(String.valueOf(strategyId), String.valueOf(orsId),
                toJson(state));
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
        broadcaster.broadcast(WsJson.event("strategy-view", WsJson.fields(
            "strategyId", String.valueOf(strategyId), "reason", "pair-state")));
        return Map.of("updated", true, "strategyId", strategyId);
    }

    @GetMapping("/{strategyId}")
    public Map<String, Object> get(@PathVariable String strategyId) {
        List<Map<String, Object>> rows = mapper.findPairState(strategyId);
        if (rows.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("strategy_id", strategyId);
            empty.put("ors_id", null);
            empty.put("state_json", "{}");
            empty.put("updated_at", null);
            empty.put("ageMs", -1);
            empty.put("stale", true);
            return empty;
        }
        Map<String, Object> row = withResponseColumns(rows.get(0));
        Object updatedAt = row.get("updated_at");
        long updatedMs = updatedAt instanceof java.sql.Timestamp timestamp
            ? timestamp.getTime()
            : updatedAt instanceof java.time.OffsetDateTime offset
                ? offset.toInstant().toEpochMilli() : 0L;
        long ageMs = updatedMs > 0
            ? Math.max(0L, System.currentTimeMillis() - updatedMs) : -1L;
        row.put("ageMs", ageMs);
        row.put("stale", ageMs < 0 || ageMs > 60_000L);
        return row;
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static Map<String, Object> withResponseColumns(Map<String, Object> row) {
        Map<String, Object> ordered = new LinkedHashMap<>();
        for (String column : PAIR_STATE_COLUMNS) {
            ordered.put(column, row.get(column));
        }
        return ordered;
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
