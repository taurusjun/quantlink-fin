package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.StrategyPnlMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.control.market.StrategyRuntimeCache;
import com.quantlink.fin.control.config.RequestIdFilter;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * V2 strategy-centric read model and the first write flows:
 * strategy fork/version, manual and unassigned attribution.
 *
 * The account remains the authority for account positions/PnL. Strategy
 * positions are a ledger built from attributed trades; a mismatch is surfaced
 * as an explicit UNASSIGNED/difference, never plugged into a strategy.
 */
@RestController
@RequestMapping("/api/v1/strategy-center")
public class StrategyCenterController {
    private final StrategyCenterMapper mapper;
    private final StrategyPnlMapper pnlMapper;
    private final StrategyRuntimeCache runtime;
    private final AuditMapper audit;
    private final MarketDataService marketData;

    public StrategyCenterController(StrategyCenterMapper mapper, StrategyPnlMapper pnlMapper,
                                    StrategyRuntimeCache runtime, AuditMapper audit,
                                    MarketDataService marketData) {
        this.mapper = mapper;
        this.pnlMapper = pnlMapper;
        this.runtime = runtime;
        this.audit = audit;
        this.marketData = marketData;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(Authentication authentication) {
        Access access = access(authentication);
        List<Map<String, Object>> strategies = new ArrayList<>();
        for (Map<String, Object> row : mapper.listStrategies(access.allowedAccounts())) {
            Map<String, Object> view = strategyView(row);
            view.put("indicators", rows(mapper.listIndicators(string(row.get("id")))));
            strategies.add(view);
        }
        List<Map<String, Object>> accounts = new ArrayList<>();
        for (Map<String, Object> row : mapper.listAccounts(access.allowedAccounts())) {
            accounts.add(accountView(row));
        }
        List<Map<String, Object>> unassigned = rows(mapper.listUnassigned(access.allowedAccounts()));
        List<Map<String, Object>> books = rows(mapper.listBooks(access.allowedAccounts()));
        long openUnassigned = unassigned.stream()
            .mapToLong(row -> number(row.get("qty"))).sum();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", Instant.now().toString());
        result.put("bookCentric", true);
        result.put("strategies", strategies);
        result.put("accounts", accounts);
        result.put("unassigned", unassigned);
        result.put("unassignedQty", openUnassigned);
        result.put("books", books);
        Map<String, Object> orderStats = mapper.todayOrderStats(access.allowedAccounts());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("strategyCount", strategies.size());
        summary.put("accountCount", accounts.size());
        summary.put("unassignedCount", unassigned.size());
        summary.put("unassignedQty", openUnassigned);
        summary.put("orderCount", orderStats == null ? 0 : number(orderStats.get("order_count")));
        summary.put("fillCount", orderStats == null ? 0 : number(orderStats.get("fill_count")));
        summary.put("rejectCount", orderStats == null ? 0 : number(orderStats.get("reject_count")));
        summary.put("recentRejectCount",
            orderStats == null ? 0 : number(orderStats.get("recent_reject_count")));
        Object lastReject = orderStats == null ? null : orderStats.get("last_reject_at");
        summary.put("lastRejectAt", lastReject instanceof java.sql.Timestamp ts
            ? ts.toInstant().toString() : lastReject);
        summary.put("rejectReason", orderStats == null ? null : orderStats.get("reject_reason"));
        Map<String, Object> blockers = mapper.recentBlockingAlerts(access.allowedAccounts());
        summary.put("blockingAlertCount",
            blockers == null ? 0 : number(blockers.get("blocking_count")));
        summary.put("blockingAlertReason",
            blockers == null ? null : blockers.get("blocking_reason"));
        result.put("summary", summary);
        return result;
    }

    /**
     * Deletes a strategy only when it has no live deployment, no open position and
     * no execution history. Anything else is refused with the reason, so a delete
     * can never orphan orders, trades or audit attribution.
     */
    @DeleteMapping("/strategies/{id}")
    public Map<String, Object> deleteStrategy(@PathVariable String id, Principal principal) {
        Map<String, Object> strategy = mapper.findStrategy(id);
        if (strategy == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        long active = mapper.countActiveDeployments(id);
        if (active > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "策略处于 ACTIVE，请先停止策略后再删除");
        }
        long running = mapper.countRunningDeployments(id);
        if (running > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "策略运行状态尚未停止（actual_state 未确认 STOPPED），请先停止并等待 Agent 确认后再删除");
        }
        long openPositions = mapper.countOpenPositions(id);
        if (openPositions > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "策略仍有持仓，请先平仓后再删除");
        }
        long orders = mapper.countOrders(id);
        long trades = mapper.countTrades(id);
        if (orders > 0 || trades > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "策略存在订单/成交历史（orders=" + orders + ", trades=" + trades
                    + "），删除会破坏归属，已拒绝");
        }
        int deleted = mapper.purgeStrategy(id);
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        String operator = principal == null ? "system" : principal.getName();
        insertAudit(operator, "STRATEGY_DELETE", id, "{}");
        return Map.of("strategyId", id, "deleted", true);
    }

    @GetMapping("/strategies/{id}")
    public Map<String, Object> strategy(@PathVariable String id,
                                        Authentication authentication,
                                        @RequestParam(defaultValue = "1") int orderPage,
                                        @RequestParam(defaultValue = "20") int orderSize,
                                        @RequestParam(defaultValue = "1") int tradePage,
                                        @RequestParam(defaultValue = "20") int tradeSize) {
        Access access = access(authentication);
        Map<String, Object> row = mapper.findStrategy(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        checkAccount(access, string(row.get("bound_account_id")));
        int op = Math.max(1, orderPage);
        int os = Math.max(1, Math.min(orderSize, 100));
        int tp = Math.max(1, tradePage);
        int ts = Math.max(1, Math.min(tradeSize, 100));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("strategy", strategyView(row));
        Map<String, Object> pairConfig = mapper.findPairConfig(id);
        result.put("quotes", scopedQuotes(row, pairConfig));
        // Agent-published positions are authoritative for real-time. If the
        // Agent has not published yet (e.g. undeployed strategy), read the
        // persisted ledger; never recompute it in the management plane.
        List<Map<String, Object>> livePositions = runtime.positions(id);
        result.put("positions", livePositions.isEmpty()
            ? rows(mapper.listPositions(id)) : normalizeRuntimePositions(livePositions));
        result.put("indicators", rows(mapper.listIndicators(id)));
        result.put("pairConfig", pairConfig);
        result.put("pnl", pnlView(id));
        result.put("orders", rows(mapper.pageOrders(id, os, (op - 1) * os)));
        result.put("orderPage", op);
        result.put("orderSize", os);
        result.put("orderCount", mapper.countOrders(id));
        result.put("trades", rows(mapper.pageTrades(id, ts, (tp - 1) * ts)));
        result.put("tradePage", tp);
        result.put("tradeSize", ts);
        result.put("tradeCount", mapper.countTrades(id));
        result.put("versions", rows(mapper.listVersions(id)));
        result.put("deployments", rows(mapper.listDeployments(id)));
        String accountId = string(row.get("bound_account_id"));
        if (accountId != null && !accountId.isBlank()) {
            Map<String, Object> account = mapper.findAccount(accountId);
            if (account != null) {
                result.put("accountContext", accountView(account));
                result.put("accountPnl", mapper.latestAccountPnl(accountId));
                result.put("accountStrategies", rows(mapper.accountStrategies(accountId)));
            }
        }
        result.put("reconciliation", mapper.latestReconciliation("STRATEGY", id));
        return result;
    }

    /**
     * Agent-owned PnL snapshots, ascending for charting. Read-only: the
     * management plane never recalculates strategy PnL here.
     */
    @GetMapping("/strategies/{id}/pnl/history")
    public List<Map<String, Object>> pnlHistory(@PathVariable String id,
                                                Authentication authentication,
                                                @RequestParam(defaultValue = "300") int limit) {
        Access access = access(authentication);
        Map<String, Object> row = mapper.findStrategy(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        checkAccount(access, string(row.get("bound_account_id")));
        int bounded = Math.max(2, Math.min(limit, 1000));
        List<Map<String, Object>> history = new ArrayList<>(pnlMapper.history(id, bounded));
        Collections.reverse(history);
        return history;
    }

    /** Audit trail for this strategy; target or payload.strategyId matches. */
    @GetMapping("/strategies/{id}/audit")
    public List<Map<String, Object>> auditTrail(@PathVariable String id,
                                                Authentication authentication,
                                                @RequestParam(defaultValue = "100") int limit) {
        Access access = access(authentication);
        Map<String, Object> row = mapper.findStrategy(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        checkAccount(access, string(row.get("bound_account_id")));
        return rows(mapper.listAudit(id, Math.max(1, Math.min(limit, 500))));
    }

    @GetMapping("/accounts/{id}")
    public Map<String, Object> account(@PathVariable String id, Authentication authentication) {
        Access access = access(authentication);
        checkAccount(access, id);
        Map<String, Object> account = mapper.findAccount(id);
        if (account == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown account: " + id);
        List<Map<String, Object>> positions = rows(mapper.accountPositions(id));
        long accountNet = 0;
        long strategyNet = 0;
        long manualNet = 0;
        long unassignedNet = 0;
        for (Map<String, Object> position : positions) {
            accountNet += number(position.get("account_net"));
            strategyNet += number(position.get("strategy_net"));
            manualNet += number(position.get("manual_net"));
            unassignedNet += number(position.get("unassigned_net"));
        }
        List<Map<String, Object>> accountStrategies = rows(mapper.accountStrategies(id));
        double strategyUnrealized = 0;
        double strategyRealized = 0;
        double strategyFees = 0;
        int coveredStrategies = 0;
        for (Map<String, Object> strategy : accountStrategies) {
            Map<String, Object> agentPnl = runtime.pnl(string(strategy.get("id")));
            if (agentPnl == null) continue;
            strategyUnrealized += doubleNumber(agentPnl.get("unrealized"));
            strategyRealized += doubleNumber(agentPnl.get("realized"));
            strategyFees += doubleNumber(agentPnl.get("fees"));
            coveredStrategies++;
        }
        Map<String, Object> accountPnl = mapper.latestAccountPnl(id);
        double accountUnrealized = accountPnl == null ? 0
            : doubleNumber(accountPnl.get("unrealized"));
        Map<String, Object> attribution = new LinkedHashMap<>();
        attribution.put("strategyUnrealized", round(strategyUnrealized));
        attribution.put("strategyRealized", round(strategyRealized));
        attribution.put("strategyFees", round(strategyFees));
        attribution.put("accountUnrealized", round(accountUnrealized));
        attribution.put("difference", round(accountUnrealized - strategyUnrealized));
        attribution.put("coveredStrategies", coveredStrategies);
        attribution.put("totalStrategies", accountStrategies.size());
        attribution.put("note", "账户快照浮动 - 已发布 Agent 策略浮动；差额含手工/未分配/未发布策略");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("account", accountView(account));
        result.put("positions", positions);
        result.put("strategies", accountStrategies);
        result.put("books", rows(mapper.listBooks(List.of(id))));
        result.put("unassigned", rows(mapper.listUnassigned(List.of(id))));
        result.put("accountPnl", accountPnl);
        result.put("pnlAttribution", attribution);
        result.put("serverTime", System.currentTimeMillis());
        result.put("summary", Map.of(
            "accountNet", accountNet,
            "strategyNet", strategyNet,
            "manualNet", manualNet,
            "unassignedNet", unassignedNet,
            "difference", accountNet - strategyNet - manualNet - unassignedNet
        ));
        return result;
    }

    @GetMapping("/unassigned")
    public Map<String, Object> unassigned(Authentication authentication) {
        Access access = access(authentication);
        List<Map<String, Object>> rows = rows(mapper.listUnassigned(access.allowedAccounts()));
        return Map.of("items", rows, "count", rows.size(),
            "qty", rows.stream().mapToLong(row -> number(row.get("qty"))).sum());
    }

    @PostMapping("/unassigned/{tradeId}/claim")
    @Transactional
    public Map<String, Object> claim(@PathVariable String tradeId,
                                     @RequestBody Map<String, String> body,
                                     Authentication authentication) {
        Access access = access(authentication);
        String bookId = body.get("bookId");
        if (bookId == null || bookId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "bookId is required");
        }
        Map<String, Object> unassigned = mapper.findUnassigned(tradeId);
        if (unassigned == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown trade");
        String accountId = string(unassigned.get("account_id"));
        checkAccount(access, accountId);
        if (!"OPEN".equals(string(unassigned.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "trade already claimed");
        }
        Map<String, Object> book = mapper.findBook(bookId);
        if (book == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown book");
        if (!accountId.equals(string(book.get("account_id")))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "book account mismatch");
        }
        String strategyId = "STRATEGY".equals(string(book.get("book_type")))
            ? string(book.get("display_name")) : null;
        String actor = authentication == null ? "system" : authentication.getName();
        String reason = body.getOrDefault("reason", "manual claim");
        if (mapper.claimUnassigned(tradeId, bookId, strategyId, actor) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "trade already claimed");
        }
        mapper.reassignTrade(tradeId, bookId, strategyId);
        mapper.insertAssignment(tradeId, bookId, (int) number(unassigned.get("qty")), reason, actor);
        insertAudit(actor, "UNASSIGNED_ASSIGN", tradeId,
            CommonConfigPayload.toJson(Map.of("bookId", bookId,
                "strategyId", strategyId == null ? "" : strategyId, "reason", reason)));
        return Map.of("claimed", true, "tradeId", tradeId, "bookId", bookId);
    }

    @PostMapping("/strategies/{id}/fork")
    @Transactional
    public Map<String, Object> fork(@PathVariable String id,
                                    @RequestBody(required = false) Map<String, String> body,
                                    Authentication authentication) {
        Access access = access(authentication);
        Map<String, Object> source = mapper.findStrategy(id);
        if (source == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy");
        checkAccount(access, string(source.get("bound_account_id")));
        Authentication auth = authentication;
        String actor = auth == null ? "system" : auth.getName();
        String suffix = forkSuffix();
        String newId = body == null || body.get("newId") == null || body.get("newId").isBlank()
            ? id + "-FORK-" + suffix : body.get("newId");
        String name = body == null || body.get("name") == null || body.get("name").isBlank()
            ? newId : body.get("name");
        String version = body == null || body.get("version") == null || body.get("version").isBlank()
            ? "v0.1.0" : body.get("version");
        if (mapper.findStrategy(newId) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "strategy already exists: " + newId);
        }
        mapper.forkStrategy(id, newId, name, version);
        mapper.insertStrategyBook(newId);
        // Indicator ids embed their owner. Clone private definitions and rewrite
        // the copied config; global/shared ids stay shared. Otherwise the copy
        // shows the source strategy's live indicators (possibly produced by
        // another Agent/venue).
        String sourceConfig = string(source.get("config_json"));
        mapper.copyIndicatorBindings(id, newId);
        // V2 bindings are separate rows; config text is copied unchanged.
        String forkedConfig = sourceConfig;
        mapper.updateStrategyConfig(newId, forkedConfig);
        mapper.insertVersion(newId, version, forkedConfig,
            string(source.get("current_version")), actor, "fork from " + id);
        mapper.copyPairConfigForFork(id, newId);
        insertAudit(actor, "STRATEGY_FORK", id,
            CommonConfigPayload.toJson(Map.of("newStrategyId", newId, "version", version)));
        return Map.of("strategyId", newId, "parentStrategyId", id,
            "version", version, "positionQty", 0);
    }

    @PutMapping("/strategies/{id}/versions")
    @Transactional
    public Map<String, Object> version(@PathVariable String id,
                                       @RequestBody Map<String, String> body,
                                       Authentication authentication) {
        Access access = access(authentication);
        Map<String, Object> source = mapper.findStrategy(id);
        if (source == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy");
        checkAccount(access, string(source.get("bound_account_id")));
        String version = body.get("version");
        String config = body.get("config");
        if (version == null || version.isBlank() || config == null || config.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "version and config are required");
        }
        String parent = string(source.get("current_version"));
        String actor = authentication == null ? "system" : authentication.getName();
        // A is the single source of truth: the version row is a full snapshot,
        // built from the current effective config plus this patch.
        String fullConfig;
        try {
            fullConfig = StrategyConfigMerge.merge(string(source.get("config_json")), config);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        try {
            StrategyConfigValidator.validate(string(source.get("strategy_type")), fullConfig);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        mapper.insertVersion(id, version, fullConfig, parent, actor,
            body.getOrDefault("changeNote", ""));
        mapper.setCurrentVersion(id, version);
        insertAudit(actor, "STRATEGY_VERSION", id,
            CommonConfigPayload.toJson(Map.of("version", version,
                "parentVersion", parent == null ? "" : parent)));
        return Map.of("strategyId", id, "version", version, "parentVersion",
            parent == null ? "" : parent);
    }

    /**
     * Quotes are only valid inside the strategy's bound counterparty/exchange
     * context. Never fall back to the global latest-tick cache: the same symbol
     * can be quoted by SimVenue, SimNow and a real broker at different prices.
     */
    private Map<String, Object> scopedQuotes(Map<String, Object> row,
                                             Map<String, Object> pairConfig) {
        String counterparty = string(row.get("bound_counterparty_id"));
        if (counterparty == null || counterparty.isBlank()) {
            return Map.of();
        }
        Set<String> instruments = new LinkedHashSet<>();
        if (pairConfig != null) {
            String leg1 = string(pairConfig.get("leg1"));
            String leg2 = string(pairConfig.get("leg2"));
            if (leg1 != null && !leg1.isBlank()) instruments.add(leg1);
            if (leg2 != null && !leg2.isBlank()) instruments.add(leg2);
        }
        if (instruments.isEmpty()) {
            String target = string(row.get("target"));
            if (target != null) {
                for (String part : target.split("/")) {
                    String instrument = part.trim();
                    if (!instrument.isBlank()) instruments.add(instrument);
                }
            }
        }
        Map<String, Object> quotes = new LinkedHashMap<>();
        for (String instrument : instruments) {
            Map<String, Object> meta = mapper.findInstrument(instrument);
            String exchange = meta == null ? "" : string(meta.get("exchange"));
            MarketDataService.Tick tick = marketData.tick(counterparty, exchange, instrument);
            if (tick == null) continue;
            Map<String, Object> quote = new LinkedHashMap<>();
            quote.put("instrumentId", tick.instrumentId());
            quote.put("exchange", exchange);
            quote.put("counterpartyId", counterparty);
            quote.put("lastPrice", tick.lastPrice());
            quote.put("bidPrice", tick.bidPrice());
            quote.put("askPrice", tick.askPrice());
            quote.put("bidQty", tick.bidQty());
            quote.put("askQty", tick.askQty());
            quote.put("changePct", tick.changePct());
            quote.put("timestampMs", tick.timestampMs());
            quote.put("source", tick.source());
            quotes.put(instrument, quote);
        }
        return quotes;
    }

    /** Single trader-facing state; desired/actual remain available for ops. */
    static String runState(Map<String, Object> row) {
        if (row.get("deployment_id") == null) return "UNDEPLOYED";
        String actual = upper(row.get("actual_state"));
        String desired = upper(row.get("desired_state"));
        String status = upper(row.get("status"));
        String deploymentStatus = upper(row.get("deployment_status"));
        String deploymentState = upper(row.get("deployment_state"));
        if (actual.equals("FAILED") || actual.equals("ERROR") || status.equals("FAILED")) {
            return "ERROR";
        }
        if (actual.equals("HALTED")) return "HALTED";
        if (actual.equals("STOPPING")) return "STOPPING";
        if (actual.equals("STOPPED")) {
            if (deploymentStatus.equals("BOUND") || deploymentState.equals("INACTIVE")) {
                return "INACTIVE";
            }
            return "STOPPED";
        }
        if (actual.equals("STARTING")
            || (desired.equals("RUNNING") && actual.equals("UNKNOWN"))) {
            return "STARTING";
        }
        if (actual.equals("RUNNING")) return "ACTIVE";
        return "INACTIVE";
    }

    private static String upper(Object value) {
        return value == null ? "" : String.valueOf(value).toUpperCase();
    }

    private Map<String, Object> strategyView(Map<String, Object> row) {
        String id = string(row.get("id"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("name", row.get("name"));
        out.put("strategyType", row.get("strategy_type"));
        out.put("target", row.get("target"));
        out.put("configJson", row.get("config_json"));
        out.put("status", row.get("status"));
        out.put("strategyStatus", row.get("strategy_status"));
        out.put("version", row.get("version"));
        out.put("currentVersion", row.get("current_version"));
        boolean hasDeployment = row.get("deployment_id") != null;
        out.put("deploymentStatus", hasDeployment
            ? String.valueOf(row.get("deployment_state")) : "UNDEPLOYED");
        out.put("deploymentState", hasDeployment ? row.get("deployment_state") : null);
        out.put("runtimeInstanceId", row.get("runtime_instance_id"));
        out.put("runtimeInstanceStatus", row.get("runtime_instance_status"));
        out.put("runtimeLastHeartbeat", row.get("runtime_last_heartbeat"));
        out.put("deploymentRequestedBy", row.get("deployment_requested_by"));
        out.put("deploymentUpdatedAt", row.get("deployment_updated_at"));
        out.put("deploymentError", row.get("deployment_error"));
        out.put("environment", row.get("deployment_mode") == null
            ? "SHADOW" : String.valueOf(row.get("deployment_mode")));
        out.put("deploymentId", row.get("deployment_id"));
        out.put("generation", row.get("generation"));
        out.put("actualState", row.get("actual_state"));
        out.put("runState", runState(row));
        out.put("accountId", row.get("bound_account_id"));
        out.put("accountName", row.get("account_name"));
        out.put("counterpartyId", row.get("bound_counterparty_id"));
        out.put("counterpartyName", row.get("counterparty_name"));
        out.put("agentId", row.get("bound_agent_id"));
        out.put("orsId", row.get("bound_ors_id"));
        out.put("targetAgentId", row.get("target_agent_id"));
        out.put("targetOrsId", row.get("target_ors_id"));
        out.put("parentStrategyId", row.get("parent_strategy_id"));
        out.put("forkedFromVersion", row.get("forked_from_version"));
        out.put("positionQty", row.get("position_qty"));
        out.put("openOrders", row.get("open_orders"));
        out.put("unassignedCount", row.get("unassigned_count"));
        out.put("exchanges", split(row.get("exchanges")));
        Map<String, Object> snapshot = pnlView(id);
        out.put("pnl", snapshot.get("pnl"));
        out.put("pnlSource", snapshot.get("source"));
        out.put("pnlAsOf", snapshot.get("asOf"));
        out.put("realizedPnl", snapshot.get("realized"));
        out.put("fees", snapshot.get("fees"));
        return out;
    }

    /**
     * Runtime positions use the SBE/camelCase shape; the management API and
     * the UI use the snake_case position contract. Convert at the boundary so
     * a live Agent position never renders as an empty table row.
     */
    private static List<Map<String, Object>> normalizeRuntimePositions(
            List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> position = new LinkedHashMap<>(row);
            putAlias(position, "instrument_id", row.get("instrumentId"));
            putAlias(position, "account_id", row.get("accountId"));
            putAlias(position, "counterparty_id", row.get("counterpartyId"));
            putAlias(position, "long_qty", row.get("longQty"));
            putAlias(position, "short_qty", row.get("shortQty"));
            putAlias(position, "avg_price", row.get("avgPrice"));
            putAlias(position, "realized_pnl", row.get("realized"));
            putAlias(position, "position_epoch", row.get("positionEpoch"));
            putAlias(position, "as_of", row.get("asOf"));
            position.putIfAbsent("source", "AGENT");
            position.putIfAbsent("exchange", row.getOrDefault("exchange", ""));
            out.add(position);
        }
        return out;
    }

    private static void putAlias(Map<String, Object> target, String key, Object value) {
        if (target.get(key) == null && value != null) target.put(key, value);
    }

    private Map<String, Object> pnlView(String strategyId) {
        Map<String, Object> cached = runtime.pnl(strategyId);
        if (cached == null) {
            Map<String, Object> missing = new LinkedHashMap<>();
            missing.put("cashFlow", 0);
            missing.put("marketValue", 0);
            missing.put("fees", 0);
            missing.put("pnl", 0);
            missing.put("realized", 0);
            missing.put("unrealized", 0);
            missing.put("positions", List.of());
            missing.put("source", "NO_AGENT_DATA");
            missing.put("asOf", Instant.now().toString());
            return missing;
        }
        return cached;
    }

    private Map<String, Object> accountView(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("name", row.get("name"));
        out.put("broker", row.get("broker"));
        out.put("counterpartyId", row.get("counterparty_id"));
        out.put("counterpartyName", row.get("counterparty_name"));
        Map<String, Object> snapshot = mapper.latestAccountPnl(String.valueOf(row.get("id")));
        out.put("balance", row.get("balance"));
        out.put("equity", snapshot == null ? null : snapshot.get("equity"));
        out.put("available", snapshot == null ? null : snapshot.get("available"));
        out.put("margin", snapshot == null ? null : snapshot.get("margin"));
        out.put("snapshotSource", snapshot == null ? "NO_SNAPSHOT" : snapshot.get("source"));
        out.put("snapshotAsOf", snapshot == null ? null : snapshot.get("as_of"));
        out.put("preCloseEquity", snapshot == null ? null : snapshot.get("pre_close_equity"));
        out.put("stale", snapshot == null || Boolean.TRUE.equals(snapshot.get("stale")));
        out.put("active", row.get("active"));
        out.put("status", row.get("status"));
        out.put("accountType", row.get("account_type"));
        out.put("positionRows", row.get("position_rows"));
        out.put("unassignedCount", row.get("unassigned_count"));
        return out;
    }

    private static String forkSuffix() {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null && !requestId.isBlank()) {
            return UUID.nameUUIDFromBytes(requestId.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 8);
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private void insertAudit(String actor, String action, String target, String payloadJson) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        audit.insertWithRequest(actor, action, target, payloadJson,
            requestId == null || requestId.isBlank() ? "unknown" : requestId);
    }

    private Access access(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        String username = authentication.getName();
        boolean admin = mapper.userIsAdmin(username) > 0;
        List<String> allowed = admin ? null : mapper.allowedAccountIds(username);
        if (!admin && (allowed == null || allowed.isEmpty())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "no account permission");
        }
        return new Access(admin, allowed);
    }

    private void checkAccount(Access access, String accountId) {
        if (access.all) return;
        if (accountId == null || !access.allowed.contains(accountId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "account permission denied");
        }
    }

    private static List<Map<String, Object>> rows(List<Map<String, Object>> input) {
        return input == null ? List.of() : input;
    }

    private static List<String> split(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return List.of();
        return List.of(String.valueOf(value).split(","));
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }

    private static double doubleNumber(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Access(boolean all, List<String> allowed) {
        List<String> allowedAccounts() {
            return all ? null : allowed;
        }
    }
}
