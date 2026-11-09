package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.StrategyPnlService;
import com.quantlink.fin.control.market.StrategyPnlSnapshotService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategies/{id}/pnl")
public class StrategyPnlController {
    private final StrategyPnlService service;
    private final StrategyPnlSnapshotService snapshots;

    public StrategyPnlController(StrategyPnlService service,
                                 StrategyPnlSnapshotService snapshots) {
        this.service = service;
        this.snapshots = snapshots;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String id) {
        StrategyPnlService.Snapshot snapshot = service.snapshot(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategyId", id);
        out.put("cashFlow", snapshot.cashFlow());
        out.put("marketValue", snapshot.marketValue());
        out.put("fees", snapshot.fees());
        out.put("pnl", snapshot.pnl());
        out.put("positions", snapshot.positions());
        return out;
    }

    @GetMapping("/history")
    public List<Map<String, Object>> history(@PathVariable String id,
                                             @RequestParam(defaultValue = "120") int limit) {
        return snapshots.history(id, limit);
    }
}
