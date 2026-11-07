package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.CommonConfigMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** Resolves global common defaults and per-strategy overrides. */
@Component
public class CommonConfigStore {
    private final CommonConfigMapper mapper;

    public CommonConfigStore(CommonConfigMapper mapper) {
        this.mapper = mapper;
    }

    public Map<String, Object> global() {
        Map<String, Object> row = mapper.findGlobal();
        return row == null ? CommonConfigDefaults.of("GLOBAL") : new LinkedHashMap<>(row);
    }

    public boolean hasOverride(String strategyId) {
        return mapper.countOverride(strategyId) > 0;
    }

    public Map<String, Object> effective(String strategyId) {
        Map<String, Object> override = mapper.findOverride(strategyId);
        if (override != null) {
            Map<String, Object> out = new LinkedHashMap<>(override);
            out.put("source", "OVERRIDE");
            return out;
        }
        Map<String, Object> out = global();
        out.put("strategy_id", strategyId);
        out.put("source", "GLOBAL");
        return out;
    }
}
