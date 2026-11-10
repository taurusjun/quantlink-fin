package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.control.market.ScopedReconciliationService;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.market.StrategyRuntimeCache;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import com.quantlink.fin.control.market.SimLocalVenueReconciler;
import com.quantlink.fin.control.market.SimVenueReconciler;
import com.quantlink.fin.control.market.CtpVenueReconciler;
import com.quantlink.fin.control.market.VenueReconciler;
import com.quantlink.fin.control.market.StrategyPositionService;
import com.quantlink.fin.control.market.TradingCalendarService;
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
    private final StrategyRuntimeCache runtime;
    private final StrategyCenterMapper accessMapper;
    private final StrategyOrderMapper orders;
    private final ReconciliationController reconciliation;
    private final SimLocalVenueReconciler venueReconciler;
    private final SimVenueReconciler simVenueReconciler;
    private final CtpVenueReconciler ctpVenueReconciler;
    private final TradingCalendarService tradingCalendar;
    private final MarketDataService marketData;
    private final AccountRiskLimitMapper accountRiskLimits;
    private final ScopedReconciliationService scopedReconciliation;
    private final boolean reconciliationGateEnabled;

    public StrategyRuntimeController(CommonConfigStore commonConfigStore,
                                     StrategyPositionService positions,
                                     StrategyRuntimeCache runtime,
                                     StrategyCenterMapper accessMapper,
                                     StrategyOrderMapper orders,
                                     ReconciliationController reconciliation,
                                     SimLocalVenueReconciler venueReconciler,
                                     SimVenueReconciler simVenueReconciler,
                                     CtpVenueReconciler ctpVenueReconciler,
                                     TradingCalendarService tradingCalendar,
                                     MarketDataService marketData,
                                     AccountRiskLimitMapper accountRiskLimits,
                                     ScopedReconciliationService scopedReconciliation,
                                     @org.springframework.beans.factory.annotation.Value(
                                         "${qf.recon.gate.enabled:false}") boolean reconciliationGateEnabled) {
        this.commonConfigStore = commonConfigStore;
        this.positions = positions;
        this.runtime = runtime;
        this.accessMapper = accessMapper;
        this.orders = orders;
        this.reconciliation = reconciliation;
        this.venueReconciler = venueReconciler;
        this.simVenueReconciler = simVenueReconciler;
        this.ctpVenueReconciler = ctpVenueReconciler;
        this.tradingCalendar = tradingCalendar;
        this.marketData = marketData;
        this.accountRiskLimits = accountRiskLimits;
        this.scopedReconciliation = scopedReconciliation;
        this.reconciliationGateEnabled = reconciliationGateEnabled;
    }

    private void requireAccount(Authentication authentication, String accountId) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,
                "authentication required");
        }
        String username = authentication.getName();
        if (accessMapper.userIsAdmin(username) > 0) return;
        java.util.List<String> allowed = accessMapper.allowedAccountIds(username);
        if (allowed == null || !allowed.contains(accountId)) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                "account permission denied");
        }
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
    public Map<String, Object> risk(@RequestParam String strategyId,
                                    Authentication authentication) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategyId", strategyId);
        out.put("limits", commonConfigStore.effective(strategyId));
        out.put("positions", positions.list(strategyId));
        // P0-03: PnL is published by the Agent. The management plane only reads
        // the cache; a missing value is UNKNOWN, not zero.
        Map<String, Object> agentPnl = runtime.pnl(strategyId);
        Object pnlValue = agentPnl == null ? null : agentPnl.get("pnl");
        out.put("pnl", pnlValue);
        out.put("pnlKnown", pnlValue instanceof Number);
        out.put("pnlSource", agentPnl == null ? "NO_AGENT_DATA" : "AGENT");
        out.put("pnlAsOf", agentPnl == null ? null : agentPnl.get("asOf"));
        out.put("openOrders", orders.countOpenOrders(strategyId));
        String tradingDay = null;
        try {
            tradingDay = tradingCalendar.tradingDayForNow().toString();
        } catch (RuntimeException ex) {
            // Calendar failure is reported separately and blocks opens.
        }
        out.put("tradedQty", tradingDay == null ? 0 : orders.tradedQty(strategyId, tradingDay));
        Integer maxPosition = orders.configInt(strategyId, "maxPosition");
        out.put("maxPosition", maxPosition == null ? 0 : maxPosition);
        Map<String, Object> account = orders.findStrategyAccount(strategyId);
        String accountId = account == null ? null : String.valueOf(account.get("account_id"));
        // P1-09: the risk snapshot exposes positions, PnL and available funds.
        // Enforce the same account-level permission as the strategy center.
        requireAccount(authentication, accountId);
        out.put("accountId", accountId);
        out.put("available", account == null ? null : account.get("available"));
        String venueType = account == null || account.get("venue_type") == null
            ? "" : String.valueOf(account.get("venue_type"));
        boolean simulatedVenue = "SIM".equalsIgnoreCase(venueType);
        out.put("venueType", venueType);
        out.put("venueId", account == null ? null : account.get("venue_id"));
        out.put("simulatedVenue", simulatedVenue);
        out.put("calendarRequired", !simulatedVenue);
        if (accountId != null) {
            out.put("accountLimits", accountRiskLimits.find(accountId));
            out.put("accountOpenOrders", orders.countOpenOrdersByAccount(accountId));
            out.put("accountTradedQty", tradingDay == null ? 0
                : orders.tradedQtyByAccount(accountId, tradingDay));
            out.put("accountGrossPosition", orders.grossPositionByAccount(accountId));
        }
        boolean reduceOnly = "true".equalsIgnoreCase(orders.findSystemState("reduce_only"));
        if (!reduceOnly && accountId != null) {
            reduceOnly = "true".equalsIgnoreCase(
                orders.findSystemState("reduce_only:account:" + accountId));
        }
        out.put("reduceOnly", reduceOnly);
        ScopedReconciliationService.State local = scopedReconciliation.check(strategyId);
        ScopedReconciliationService.State accountState = accountId == null ? null
            : scopedReconciliation.checkAccount(accountId);
        boolean localPass = local.passed();
        boolean accountPass = accountState == null || accountState.passed();
        String venueId = account == null || account.get("venue_id") == null
            ? "" : String.valueOf(account.get("venue_id"));
        VenueReconciler.Result venue = "SIMVENUE".equalsIgnoreCase(venueId)
            ? simVenueReconciler.check()
            : simulatedVenue ? venueReconciler.check()
            : ctpVenueReconciler.check(accountId);
        out.put("reconciliationGateEnabled", reconciliationGateEnabled);
        out.put("localReconciliationScope", "STRATEGY");
        out.put("localReconciliationPass", localPass);
        out.put("localReconciliationIssues", local.issues());
        out.put("localReconciliationLastSuccess", local.lastSuccessAt());
        out.put("localReconciliationFailures", local.consecutiveFailures());
        out.put("accountReconciliationScope", "ACCOUNT");
        out.put("accountReconciliationPass", accountPass);
        out.put("accountReconciliationIssues", accountState == null
            ? java.util.List.of() : accountState.issues());
        out.put("accountReconciliationLastSuccess", accountState == null
            ? null : accountState.lastSuccessAt());
        out.put("accountReconciliationFailures", accountState == null
            ? 0 : accountState.consecutiveFailures());
        out.put("reconciliationScope", venue.scope());
        out.put("venueAvailable", venue.available());
        out.put("venueReconciliationAvailable", venue.available());
        out.put("venueReconciliationPass", venue.passed());
        out.put("venueDifferences", venue.differences());
        out.put("reconciliationPass", !reconciliationGateEnabled
            || (localPass && accountPass && venue.passed()));
        TradingCalendarService.Status calendar = tradingCalendar.status();
        out.put("calendarAvailable", calendar.available());
        out.put("tradingDay", tradingCalendar.tradingDayAllowedNow());
        try {
            out.put("tradingDayLabel", tradingCalendar.tradingDayForNow().toString());
        } catch (RuntimeException ex) {
            out.put("tradingDayLabel", "");
        }
        out.put("nextTradingDay", calendar.nextTradingDay());
        Map<String, Object> market = new LinkedHashMap<>();
        for (MarketDataService.Tick tick : marketData.snapshot()) {
            Map<String, Object> quote = new LinkedHashMap<>();
            quote.put("lastPrice", tick.lastPrice());
            quote.put("bidPrice", tick.bidPrice());
            quote.put("askPrice", tick.askPrice());
            quote.put("timestampMs", tick.timestampMs());
            quote.put("source", tick.source());
            market.put(tick.instrumentId(), quote);
        }
        out.put("market", market);
        out.put("serverTime", System.currentTimeMillis());
        return out;
    }
}
