package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.market.ScopedReconciliationService;
import com.quantlink.fin.control.market.StrategyPnlService;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final StrategyPnlService pnl;
    private final ScopedReconciliationService reconciliation;
    private final AuditMapper audit;

    public StrategyCenterController(StrategyCenterMapper mapper, StrategyPnlService pnl,
                                    ScopedReconciliationService reconciliation,
                                    AuditMapper audit) {
        this.mapper = mapper;
        this.pnl = pnl;
        this.reconciliation = reconciliation;
        this.audit = audit;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(Authentication authentication) {
        Access access = access(authentication);
        List<Map<String, Object>> strategies = new ArrayList<>();
        for (Map<String, Object> row : mapper.listStrategies(access.allowedAccounts())) {
            strategies.add(strategyView(row));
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
        result.put("summary", Map.of(
            "strategyCount", strategies.size(),
            "accountCount", accounts.size(),
            "unassignedCount", unassigned.size(),
            "unassignedQty", openUnassigned
        ));
        return result;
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
        result.put("positions", rows(mapper.listPositions(id)));
        result.put("indicators", rows(mapper.listIndicators(id)));
        result.put("pairConfig", mapper.findPairConfig(id));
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
        try {
            ScopedReconciliationService.State state = reconciliation.check(id);
            result.put("reconciliation", Map.of(
                "scope", "STRATEGY",
                "passed", state.passed(),
                "issues", state.issues(),
                "lastSuccessAt", state.lastSuccessAt() == null ? "" : state.lastSuccessAt(),
                "consecutiveFailures", state.consecutiveFailures()
            ));
        } catch (RuntimeException ex) {
            result.put("reconciliation", Map.of("scope", "STRATEGY", "passed", false,
                "issues", List.of("reconciliation unavailable"), "consecutiveFailures", 0));
        }
        return result;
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
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("account", accountView(account));
        result.put("positions", positions);
        result.put("strategies", rows(mapper.accountStrategies(id)));
        result.put("books", rows(mapper.listBooks(List.of(id))));
        result.put("unassigned", rows(mapper.listUnassigned(List.of(id))));
        result.put("accountPnl", mapper.latestAccountPnl(id));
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
        audit.insert(actor, "UNASSIGNED_ASSIGN", tradeId,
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
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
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
        mapper.copyVersionForFork(id, newId, version, actor, "fork from " + id);
        mapper.copyPairConfigForFork(id, newId);
        mapper.copyIndicatorsForFork(id, newId);
        audit.insert(actor, "STRATEGY_FORK", id,
            CommonConfigPayload.toJson(Map.of("newStrategyId", newId, "version", version)));
        return Map.of("strategyId", newId, "parentStrategyId", id,
            "version", version, "positionQty", 0);
    }

    @PutMapping("/strategies/{id}/versions")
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
        mapper.insertVersion(id, version, config, parent, actor,
            body.getOrDefault("changeNote", ""));
        mapper.setCurrentVersion(id, version);
        audit.insert(actor, "STRATEGY_VERSION", id,
            CommonConfigPayload.toJson(Map.of("version", version,
                "parentVersion", parent == null ? "" : parent)));
        return Map.of("strategyId", id, "version", version, "parentVersion",
            parent == null ? "" : parent);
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
        out.put("deploymentStatus", row.get("deployment_status"));
        out.put("deploymentState", row.get("deployment_state"));
        out.put("deploymentId", row.get("deployment_id"));
        out.put("generation", row.get("generation"));
        out.put("actualState", row.get("actual_state"));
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
        out.put("realizedPnl", snapshot.get("cashFlow"));
        out.put("fees", snapshot.get("fees"));
        return out;
    }

    private Map<String, Object> pnlView(String strategyId) {
        try {
            StrategyPnlService.Snapshot snapshot = pnl.snapshot(strategyId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("cashFlow", round(snapshot.cashFlow()));
            out.put("marketValue", round(snapshot.marketValue()));
            out.put("fees", round(snapshot.fees()));
            out.put("pnl", round(snapshot.pnl()));
            out.put("positions", snapshot.positions());
            out.put("source", "STRATEGY_LEDGER");
            out.put("asOf", Instant.now().toString());
            return out;
        } catch (RuntimeException ex) {
            return Map.of("cashFlow", 0, "marketValue", 0, "fees", 0, "pnl", 0,
                "positions", List.of(), "source", "UNAVAILABLE",
                "asOf", Instant.now().toString());
        }
    }

    private Map<String, Object> accountView(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("name", row.get("name"));
        out.put("broker", row.get("broker"));
        out.put("counterpartyId", row.get("counterparty_id"));
        out.put("counterpartyName", row.get("counterparty_name"));
        out.put("balance", row.get("balance"));
        out.put("equity", row.get("balance"));
        out.put("available", row.get("available"));
        out.put("margin", row.get("margin"));
        out.put("active", row.get("active"));
        out.put("status", row.get("status"));
        out.put("accountType", row.get("account_type"));
        out.put("positionRows", row.get("position_rows"));
        out.put("unassignedCount", row.get("unassigned_count"));
        return out;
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

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Access(boolean all, List<String> allowed) {
        List<String> allowedAccounts() {
            return all ? null : allowed;
        }
    }
}
