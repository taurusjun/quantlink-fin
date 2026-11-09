package com.quantlink.fin.control.market;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Read-only cache of Agent-published strategy data. No calculations here. */
@Service
public class StrategyRuntimeCache {
    private final Map<String, Map<String, Object>> pnl = new ConcurrentHashMap<>();
    private final Map<String, List<Map<String, Object>>> positions = new ConcurrentHashMap<>();

    public void putPnl(String strategyId, Map<String, Object> value) {
        pnl.put(strategyId, value);
    }

    public void putPositions(String strategyId, List<Map<String, Object>> value) {
        positions.put(strategyId, value);
    }

    public Map<String, Object> pnl(String strategyId) {
        return pnl.get(strategyId);
    }

    public List<Map<String, Object>> positions(String strategyId) {
        return positions.getOrDefault(strategyId, List.of());
    }
}
