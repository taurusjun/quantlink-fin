package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import com.quantlink.fin.control.market.StrategyPnlService;
import com.quantlink.fin.control.market.StrategyPositionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy-runtime")
public class StrategyRuntimeController {
    private final CommonConfigStore commonConfigStore;
    private final StrategyPositionService positions;
    private final StrategyPnlService pnl;
    private final StrategyOrderMapper orders;
    private final ReconciliationController reconciliation;
    private final boolean reconciliationGateEnabled;

    public StrategyRuntimeController(CommonConfigStore commonConfigStore,
                                     StrategyPositionService positions,
                                     StrategyPnlService pnl,
                                     StrategyOrderMapper orders,
                                     ReconciliationController reconciliation,
                                     @org.springframework.beans.factory.annotation.Value(
                                         "${qf.recon.gate.enabled:false}") boolean reconciliationGateEnabled) {
        this.commonConfigStore = commonConfigStore;
        this.positions = positions;
        this.pnl = pnl;
        this.orders = orders;
        this.reconciliation = reconciliation;
        this.reconciliationGateEnabled = reconciliationGateEnabled;
    }

    @GetMapping("/common")
    public Map<String, Object> common(@RequestParam String strategyId) {
        return commonConfigStore.effective(strategyId);
    }

    /**
     * Fail-closed pre-trade snapshot consumed by the runner at startup and
     * periodically. It is deliberately outside the tick path; a runner must
     * not publish risk-increasing orders when this snapshot is stale.
     */
    @GetMapping("/risk")
    public Map<String, Object> risk(@RequestParam String strategyId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategyId", strategyId);
        out.put("limits", commonConfigStore.effective(strategyId));
        out.put("positions", positions.list(strategyId));
        out.put("pnl", pnl.totalPnl(strategyId));
        out.put("openOrders", orders.countOpenOrders(strategyId));
        out.put("tradedQty", orders.tradedQty(strategyId));
        Integer maxPosition = orders.configInt(strategyId, "maxPosition");
        out.put("maxPosition", maxPosition == null ? 0 : maxPosition);
        Map<String, Object> account = orders.findStrategyAccount(strategyId);
        out.put("accountId", account == null ? null : account.get("account_id"));
        out.put("available", account == null ? null : account.get("available"));
        out.put("reduceOnly", "true".equalsIgnoreCase(orders.findSystemState("reduce_only")));
        out.put("reconciliationGateEnabled", reconciliationGateEnabled);
        out.put("reconciliationPass", reconciliationGateEnabled
            ? Boolean.TRUE.equals(reconciliation.consistency().get("passed")) : true);
        out.put("serverTime", System.currentTimeMillis());
        return out;
    }
}
