package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import com.quantlink.fin.control.mapper.RuntimeRiskReportMapper;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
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
    private final RuntimeRiskReportMapper riskReports;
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
                                     RuntimeRiskReportMapper riskReports,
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
        this.riskReports = riskReports;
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


    /**
     * W2-04: the runtime computes limit/used/remaining/utilization from its own
     * risk snapshot and reports it here. The control plane only stores and
     * displays; it never derives utilization from positions.
     */
    @PostMapping("/risk-report")
    public Map<String, Object> storeRiskReport(@RequestBody Map<String, Object> body) {
        String strategyId = reportString(body.get("strategyId"));
        String accountId = reportString(body.get("accountId"));
        if (strategyId.isBlank() || accountId.isBlank()) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                "strategyId and accountId are required");
        }
        if (accessMapper.findStrategy(strategyId) == null) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,
                "unknown strategy: " + strategyId);
        }
        Map<String, Object> limits = reportMap(body.get("limits"));
        Map<String, Object> used = reportMap(body.get("used"));
        Map<String, Object> remaining = reportMap(body.get("remaining"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("strategyId", strategyId);
        row.put("accountId", accountId);
        row.put("asOf", reportTimestamp(body.get("asOf")));
        row.put("maxOpenOrders", (int) reportNumber(limits.get("maxOpenOrders")));
        row.put("usedOpenOrders", (int) reportNumber(used.get("openOrders")));
        row.put("remainingOpenOrders", (int) reportNumber(remaining.get("openOrders")));
        row.put("maxTradedQty", (long) reportNumber(limits.get("maxTradedQty")));
        row.put("usedTradedQty", (long) reportNumber(used.get("tradedQty")));
        row.put("remainingTradedQty", (long) reportNumber(remaining.get("tradedQty")));
        row.put("maxGrossPosition", (int) reportNumber(limits.get("maxGrossPosition")));
        row.put("usedGrossPosition", (int) reportNumber(used.get("grossPosition")));
        row.put("remainingGrossPosition", (int) reportNumber(remaining.get("grossPosition")));
        row.put("maxNotional", reportNumber(limits.get("maxNotional")));
        row.put("usedNotional", reportNumber(used.get("notional")));
        row.put("remainingNotional", reportNumber(remaining.get("notional")));
        Object utilization = body.get("utilization");
        row.put("utilization", utilization instanceof Number n ? n.doubleValue() : null);
        row.put("source", "RUNTIME");
        riskReports.upsert(row);
        return Map.of("stored", true, "strategyId", strategyId, "accountId", accountId);
    }

    @GetMapping("/risk-report")
    public Map<String, Object> riskReport(@RequestParam String accountId,
                                          Authentication authentication) {
        requireAccount(authentication, accountId);
        Map<String, Object> row = riskReports.findLatestByAccount(accountId);
        if (row == null) {
            return Map.of("accountId", accountId, "available", false);
        }
        return riskReportView(row);
    }

    private static Map<String, Object> riskReportView(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", row.get("account_id"));
        out.put("strategyId", row.get("strategy_id"));
        Object asOf = row.get("as_of");
        out.put("asOf", asOf instanceof Timestamp ts ? ts.toInstant().toString() : asOf);
        out.put("limits", Map.of(
            "maxOpenOrders", row.get("max_open_orders"),
            "maxTradedQty", row.get("max_traded_qty"),
            "maxGrossPosition", row.get("max_gross_position"),
            "maxNotional", row.get("max_notional")));
        out.put("used", Map.of(
            "openOrders", row.get("used_open_orders"),
            "tradedQty", row.get("used_traded_qty"),
            "grossPosition", row.get("used_gross_position"),
            "notional", row.get("used_notional")));
        out.put("remaining", Map.of(
            "openOrders", row.get("remaining_open_orders"),
            "tradedQty", row.get("remaining_traded_qty"),
            "grossPosition", row.get("remaining_gross_position"),
            "notional", row.get("remaining_notional")));
        out.put("utilization", row.get("utilization"));
        out.put("source", row.get("source"));
        out.put("available", true);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> reportMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static String reportString(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static double reportNumber(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static Timestamp reportTimestamp(Object value) {
        if (value == null) return Timestamp.from(Instant.now());
        try {
            return Timestamp.from(Instant.parse(String.valueOf(value)));
        } catch (RuntimeException ex) {
            return Timestamp.from(Instant.now());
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
        // Quotes are intentionally not returned here. The caller must resolve
        // the strategy's bound counterparty/exchange and use the scoped quote
        // API; there is no global instrument price.
        out.put("serverTime", System.currentTimeMillis());
        return out;
    }
}
