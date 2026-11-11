package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyCenterMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Enforces the indicator ownership rule without rejecting shared/global
 * indicators ({@code indicator_defs.strategy_id IS NULL}).
 *
 * <p>A strategy may reference a global indicator or an indicator owned by
 * itself. An indicator owned by another strategy is rejected. Missing ids are
 * rejected as well; a missing id cannot be treated as "global".</p>
 */
public final class StrategyIndicatorOwnership {
    private StrategyIndicatorOwnership() {
    }

    public static void validate(StrategyCenterMapper mapper, String strategyId, String configJson) {
        List<String> ids = StrategyIndicatorRemap.indicatorIds(configJson);
        if (ids.isEmpty()) return;
        Map<String, String> owners = owners(mapper, ids);
        for (String id : ids) {
            if (!owners.containsKey(id)) {
                throw new IllegalArgumentException("indicator " + id + " does not exist");
            }
            String owner = owners.get(id);
            if (owner != null && !owner.isBlank() && !owner.equals(strategyId)) {
                throw new IllegalArgumentException("indicator " + id
                    + " is owned by strategy " + owner + ", not " + strategyId);
            }
        }
    }

    /**
     * Batch owner lookup. {@code null} means the definition is global/shared;
     * an absent key means the definition does not exist.
     */
    public static Map<String, String> owners(StrategyCenterMapper mapper, Iterable<String> ids) {
        Set<String> unique = new LinkedHashSet<>();
        for (String id : ids) {
            if (id != null && !id.isBlank()) unique.add(id);
        }
        if (unique.isEmpty()) return Map.of();

        List<Map<String, Object>> rows = mapper.indicatorOwners(new ArrayList<>(unique));
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("id");
            if (id == null) continue;
            Object owner = row.get("strategy_id");
            out.put(String.valueOf(id), owner == null ? null : String.valueOf(owner));
        }
        return out;
    }
}
