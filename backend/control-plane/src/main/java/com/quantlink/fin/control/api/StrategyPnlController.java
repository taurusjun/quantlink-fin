package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.StrategyRuntimeCache;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only projection of Agent-published strategy PnL. */
@RestController
@RequestMapping("/api/v1/strategies/{id}/pnl")
public class StrategyPnlController {
    private final StrategyRuntimeCache runtime;

    public StrategyPnlController(StrategyRuntimeCache runtime) {
        this.runtime = runtime;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String id) {
        Map<String, Object> cached = runtime.pnl(id);
        if (cached != null) return cached;
        Map<String, Object> missing = new LinkedHashMap<>();
        missing.put("strategyId", id);
        missing.put("source", "NO_AGENT_DATA");
        missing.put("pnl", 0);
        missing.put("positions", java.util.List.of());
        return missing;
    }
}
