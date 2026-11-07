package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.StrategyPnlService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategies/{id}/pnl")
public class StrategyPnlController {
    private final StrategyPnlService service;

    public StrategyPnlController(StrategyPnlService service) {
        this.service = service;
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
}
