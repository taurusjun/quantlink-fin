package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CarryDeskMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.StrategyDeploymentMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Volatility desk API.
 *
 * <p>Read side: projects the runner's snapshots and never derives market
 * values. Write side: drafts, parameter publishing and the order ticket guard;
 * publishing only writes a new strategy version, the ticket delegates to the
 * manual-order path after checking the limits the runner published.</p>
 */
@RestController
public class CarryDeskController {
    private static final int BLOTTER_LIMIT = 50;
    private static final int OVERVIEW_OPPORTUNITIES = 8;
    private static final String PENDING = "PENDING_CONFIRM";
    private static final String BLOCKED = "BLOCKED";

    private final CarryDeskMapper mapper;
    private final StrategyCenterMapper strategies;
    private final StrategyDeploymentMapper deployments;
    private final AccountAccessService access;
    private final AuditMapper audit;
    private final TradingController trading;
    private final ApiMapper instruments;

    public CarryDeskController(CarryDeskMapper mapper, StrategyCenterMapper strategies,
                               StrategyDeploymentMapper deployments, AccountAccessService access,
                               AuditMapper audit, TradingController trading, ApiMapper instruments) {
        this.mapper = mapper;
        this.strategies = strategies;
        this.deployments = deployments;
        this.access = access;
        this.audit = audit;
        this.trading = trading;
        this.instruments = instruments;
    }

    /** Runner-facing: drafts and bands of one strategy. Read on the runner's state thread. */
    @GetMapping("/api/v1/strategy-runtime/carry")
    public Map<String, Object> runtime(@RequestParam String strategyId) {
        Map<String, Object> strategy = requireCarry(strategyId);
        CarryParams.CarryBlock block = CarryParams.carryBlock(text(strategy.get("config_json")));
        List<Map<String, Object>> drafts = new ArrayList<>();
        for (Map<String, Object> row : mapper.listDrafts(strategyId)) {
            CarryParams.Draft draft = CarryParams.stored((int) CarrySnapshotView.number(row.get("expiry")),
                text(row.get("draft_json")));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("expiry", draft.expiry());
            out.put("draftHash", draft.hash());
            out.put("pivotShiftVolPt", draft.pivotShiftVolPt());
            out.put("contracts", contractNodes(draft));
            drafts.add(out);
        }
        List<Map<String, Object>> bands = new ArrayList<>();
        for (Map<String, Object> row : mapper.listBands()) {
            int expiry = (int) CarrySnapshotView.number(row.get("expiry"));
            if (!block.product().equals(text(row.get("product")))
                || !block.underlyings().containsKey(expiry)) {
                continue;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("expiry", expiry);
            out.put("asOf", text(row.get("asOf")));
            out.put("halfWidthVolPt", row.get("half_width_vol_pt"));
            out.put("wingHalfWidthVolPt", row.get("wing_half_width_vol_pt"));
            out.put("sampleDays", row.get("sample_days"));
            bands.add(out);
        }
        return Map.of("strategyId", strategyId,
            "version", text(strategy.get("current_version")),
            "product", block.product(), "drafts", drafts, "bands", bands);
    }

    @GetMapping("/api/v1/vol-desk/overview")
    public Map<String, Object> overview(Authentication authentication) {
        Access scope = scope(authentication);
        Map<String, Map<String, Object>> states = new HashMap<>();
        for (Map<String, Object> row : mapper.listStates()) {
            states.put(text(row.get("strategy_id")), row);
        }
        long now = System.currentTimeMillis();
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> productNames = new ArrayList<>();
        Set<String> products = new LinkedHashSet<>();
        int pending = 0;
        int risks = 0;
        List<Map<String, Object>> opportunities = new ArrayList<>();
        List<Map<String, Object>> riskRows = new ArrayList<>();
        for (Map<String, Object> strategy : strategies.listStrategies(scope.allowedAccounts())) {
            if (!CarryStateController.STRATEGY_TYPE.equals(text(strategy.get("strategy_type")))) continue;
            CarrySnapshotView.Snapshot snapshot = CarrySnapshotView.parse(
                states.get(text(strategy.get("id"))), now);
            for (Map<String, Object> row : CarrySnapshotView.rows(strategy, snapshot)) {
                rows.add(row);
                if (products.add(text(row.get("product")))) {
                    productNames.add(text(row.get("productName")));
                }
                boolean stale = Boolean.TRUE.equals(row.get("stale"));
                String state = text(row.get("openState"));
                if (!stale && PENDING.equals(state)) {
                    pending += (int) CarrySnapshotView.number(row.get("buyOpportunities"))
                        + (int) CarrySnapshotView.number(row.get("sellOpportunities"));
                    for (Map<String, Object> opportunity
                        : CarrySnapshotView.rows(row.get("opportunities"))) {
                        Map<String, Object> out = new LinkedHashMap<>(opportunity);
                        out.put("strategyId", row.get("strategyId"));
                        out.put("product", row.get("product"));
                        out.put("productName", row.get("productName"));
                        out.put("expiry", row.get("expiry"));
                        opportunities.add(out);
                    }
                }
                if (!stale && BLOCKED.equals(state)) {
                    risks++;
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("strategyId", row.get("strategyId"));
                    out.put("product", row.get("product"));
                    out.put("productName", row.get("productName"));
                    out.put("expiry", row.get("expiry"));
                    out.put("blockReasons", row.get("blockReasons"));
                    riskRows.add(out);
                }
            }
        }
        rows.sort(Comparator.comparing((Map<String, Object> row) -> text(row.get("product")))
            .thenComparingInt(row -> (int) CarrySnapshotView.number(row.get("expiry"))));
        riskRows.sort(Comparator.comparing((Map<String, Object> row) -> text(row.get("product")))
            .thenComparingInt(row -> (int) CarrySnapshotView.number(row.get("expiry"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", Instant.now().toString());
        out.put("products", products.size());
        out.put("productNames", productNames);
        out.put("expiries", rows.size());
        out.put("pendingOpportunities", pending);
        out.put("riskHints", risks);
        out.put("rows", rows);
        out.put("opportunities", opportunities.subList(0,
            Math.min(opportunities.size(), OVERVIEW_OPPORTUNITIES)));
        out.put("risks", riskRows);
        return out;
    }

    @GetMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}")
    public Map<String, Object> detail(@PathVariable String id, @PathVariable int expiry,
                                       Authentication authentication) {
        Access scope = scope(authentication);
        Map<String, Object> strategy = requireCarry(id);
        checkAccount(scope, accountId(strategy));
        long now = System.currentTimeMillis();
        CarrySnapshotView.Snapshot snapshot = snapshot(id, now);
        Map<String, Object> expiryState = null;
        Set<String> known;
        if (snapshot == null) {
            known = knownInstruments(underlyingOf(strategy, expiry), expiry);
        } else {
            expiryState = snapshot.expiry(expiry);
            if (expiryState == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "expiry is not monitored by this strategy: " + expiry);
            }
            known = CarrySnapshotView.instruments(expiryState);
        }
        Map<String, Object> draft = draftView(draftRow(id, expiry));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", Instant.now().toString());
        out.put("strategy", strategyView(strategy, snapshot));
        out.put("expiry", expiryState);
        out.put("stale", snapshot != null && snapshot.stale());
        out.put("ageMs", snapshot == null ? null : snapshot.ageMs());
        out.put("draft", draft);
        out.put("preview", CarrySnapshotView.preview(snapshot, expiry,
            draft == null ? null : text(draft.get("draftHash"))));
        out.put("knownInstruments", new ArrayList<>(known));
        out.put("blotter", blotter(scope, strategy, accountId(strategy), known));
        return out;
    }

    @PutMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}/draft")
    public Map<String, Object> saveDraft(@PathVariable String id, @PathVariable int expiry,
                                         @RequestBody Map<String, Object> body,
                                         Authentication authentication) {
        Map<String, Object> strategy = writableStrategy(id, authentication);
        requireConfiguredExpiry(strategy, expiry);
        CarrySnapshotView.Snapshot snapshot = snapshot(id, System.currentTimeMillis());
        Map<String, Object> expiryState = snapshot == null ? null : snapshot.expiry(expiry);
        Set<String> known = CarrySnapshotView.instruments(expiryState);
        if (known.isEmpty()) known = knownInstruments(underlyingOf(strategy, expiry), expiry);
        CarryParams.Draft draft;
        try {
            draft = CarryParams.draft(expiry, body, known);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        String actor = authentication.getName();
        mapper.upsertDraft(id, expiry, draft.json(), draft.hash(), actor);
        audit.insert(actor, "CARRY_DRAFT_SAVE", id, CommonConfigPayload.toJson(Map.of(
            "expiry", expiry, "draftHash", draft.hash(),
            "pivotShiftVolPt", draft.pivotShiftVolPt())));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("draft", draftView(draftRow(id, expiry)));
        // The runner computes the impact preview and publishes it with its next snapshot.
        out.put("preview", null);
        return out;
    }

    @DeleteMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}/draft")
    public Map<String, Object> discardDraft(@PathVariable String id, @PathVariable int expiry,
                                            Authentication authentication) {
        writableStrategy(id, authentication);
        int deleted = mapper.deleteDraft(id, expiry);
        audit.insert(authentication.getName(), "CARRY_DRAFT_DISCARD", id,
            CommonConfigPayload.toJson(Map.of("expiry", expiry)));
        return Map.of("strategyId", id, "expiry", expiry, "discarded", deleted);
    }

    /** Publishes the draft into a new strategy version. Does not send any order. */
    @PostMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}/publish")
    @Transactional
    public Map<String, Object> publish(@PathVariable String id, @PathVariable int expiry,
                                       @RequestBody(required = false) Map<String, Object> body,
                                       Authentication authentication) {
        Map<String, Object> strategy = writableStrategy(id, authentication);
        Map<String, Object> row = draftRow(id, expiry);
        if (row == null) throw conflict("NO_DRAFT", "没有待发布的草稿");
        CarryParams.Draft draft = CarryParams.stored(expiry, text(row.get("draft_json")));
        expect(body, "expectedDraftHash", draft.hash());
        expect(body, "expectedVersion", text(strategy.get("current_version")));
        String merged = CarryParams.publish(text(strategy.get("config_json")), draft);
        String actor = authentication.getName();
        String next = newVersion(strategy, merged, actor, "发布草稿 " + expiry);
        mapper.deleteDraft(id, expiry);
        audit.insert(actor, "CARRY_PARAM_PUBLISH", id, CommonConfigPayload.toJson(Map.of(
            "expiry", expiry, "version", next, "parentVersion",
            text(strategy.get("current_version")), "pivotShiftVolPt", draft.pivotShiftVolPt(),
            "contracts", draft.contracts().size())));
        return Map.of("strategyId", id, "expiry", expiry, "version", next,
            "pivotShiftVolPt", draft.pivotShiftVolPt());
    }

    /** Back to the model curve: every override of the expiry is cleared in a new version. */
    @PostMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}/reset")
    @Transactional
    public Map<String, Object> reset(@PathVariable String id, @PathVariable int expiry,
                                     @RequestBody(required = false) Map<String, Object> body,
                                     Authentication authentication) {
        Map<String, Object> strategy = writableStrategy(id, authentication);
        requireConfiguredExpiry(strategy, expiry);
        expect(body, "expectedVersion", text(strategy.get("current_version")));
        String merged = CarryParams.reset(text(strategy.get("config_json")), expiry);
        String actor = authentication.getName();
        String next = newVersion(strategy, merged, actor, "恢复模型 " + expiry);
        mapper.deleteDraft(id, expiry);
        audit.insert(actor, "CARRY_PARAM_RESET", id, CommonConfigPayload.toJson(Map.of(
            "expiry", expiry, "version", next)));
        return Map.of("strategyId", id, "expiry", expiry, "version", next);
    }

    @PostMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}/ticket/preview")
    public Map<String, Object> ticketPreview(@PathVariable String id, @PathVariable int expiry,
                                             @RequestBody CarryTicketGuard.Ticket ticket,
                                             Authentication authentication) {
        Map<String, Object> strategy = requireCarry(id);
        access.requireRead(AccountAccessService.username(authentication), accountId(strategy));
        CarryTicketGuard.Decision decision = guard(id, expiry, ticket);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", decision.ok());
        out.put("code", decision.code());
        out.put("message", decision.message());
        out.putAll(decision.detail());
        if (decision.ok()) {
            out.put("manual", trading.previewOrder(manualRequest(strategy, ticket), authentication));
        }
        return out;
    }

    @PostMapping("/api/v1/vol-desk/strategies/{id}/expiries/{expiry}/ticket")
    public Map<String, Object> ticket(@PathVariable String id, @PathVariable int expiry,
                                      @RequestBody CarryTicketGuard.Ticket ticket,
                                      Authentication authentication,
                                      @RequestHeader(value = "Idempotency-Key", required = false)
                                      String idempotencyKey,
                                      HttpServletRequest http) {
        Map<String, Object> strategy = writableStrategy(id, authentication);
        CarryTicketGuard.Decision decision = guard(id, expiry, ticket);
        if (!decision.ok()) throw CarryTicketGuard.conflict(decision);
        return trading.manualOrder(manualRequest(strategy, ticket), authentication,
            idempotencyKey, http);
    }

    private CarryTicketGuard.Decision guard(String id, int expiry, CarryTicketGuard.Ticket ticket) {
        CarrySnapshotView.Snapshot snapshot = snapshot(id, System.currentTimeMillis());
        Map<String, Object> expiryState = snapshot == null ? null : snapshot.expiry(expiry);
        return CarryTicketGuard.check(expiryState, snapshot == null ? null : snapshot.version(),
            snapshot != null && snapshot.stale(), ticket);
    }

    private TradingController.ManualOrderRequest manualRequest(Map<String, Object> strategy,
                                                               CarryTicketGuard.Ticket ticket) {
        String side = ticket.side() == null ? "" : ticket.side().toUpperCase();
        side = switch (side) { case "BUY", "B" -> "B"; case "SELL", "S" -> "S"; default -> side; };
        return new TradingController.ManualOrderRequest(accountId(strategy),
            ticket.instrumentId(), side, ticket.price(), ticket.qty(), true,
            text(strategy.get("bound_counterparty_id")), "OPEN",
            ticket.timeInForce() == null || ticket.timeInForce().isBlank()
                ? "IOC" : ticket.timeInForce().toUpperCase(),
            "LIMIT", false);
    }

    /** Writes the new version snapshot and points strategy and deployments at it. */
    private String newVersion(Map<String, Object> strategy, String mergedConfig, String actor,
                              String note) {
        String id = text(strategy.get("id"));
        try {
            StrategyConfigValidator.validate(CarryStateController.STRATEGY_TYPE, mergedConfig);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        List<String> existing = strategies.listVersions(id).stream()
            .map(row -> text(row.get("version"))).toList();
        String next = CarryParams.nextVersion(existing);
        String parent = text(strategy.get("current_version"));
        strategies.insertVersion(id, next, mergedConfig, parent, actor, note);
        strategies.setCurrentVersion(id, next);
        String hash = sha256(mergedConfig);
        // The deployment pins a version; re-point it without a new generation so
        // the running runner hot-loads the parameters instead of restarting.
        List<Map<String, Object>> rows = strategies.listDeployments(id);
        if (!rows.isEmpty()) {
            deployments.retargetVersion(id, next, hash);
            for (Map<String, Object> deployment : rows) {
                deployments.insertHistory(
                    (long) CarrySnapshotView.number(deployment.get("deployment_id")), next, hash,
                    (long) CarrySnapshotView.number(deployment.get("generation")), actor);
            }
        }
        return next;
    }

    private Map<String, Object> blotter(Access scope, Map<String, Object> strategy,
                                        String accountId, Set<String> instrumentIds) {
        Map<String, Object> out = new LinkedHashMap<>();
        String id = text(strategy.get("id"));
        if (accountId == null || accountId.isBlank() || instrumentIds.isEmpty()) {
            out.put("orders", List.of());
            out.put("trades", List.of());
            out.put("positions", List.of());
            return out;
        }
        List<String> ids = new ArrayList<>(instrumentIds);
        out.put("orders", mapper.deskOrders(id, accountId, ids, BLOTTER_LIMIT));
        out.put("trades", mapper.deskTrades(accountId, ids, BLOTTER_LIMIT));
        List<Map<String, Object>> positions = new ArrayList<>();
        for (Map<String, Object> position : strategies.listPositions(id)) {
            if (!instrumentIds.contains(text(position.get("instrument_id")))) continue;
            positions.add(owned(position, "STRATEGY"));
        }
        for (Map<String, Object> position : strategies.manualBookPositions(scope.allowedAccounts())) {
            if (!accountId.equals(text(position.get("account_id")))
                || !instrumentIds.contains(text(position.get("instrument_id")))) {
                continue;
            }
            if ((long) CarrySnapshotView.number(position.get("long_qty"))
                - (long) CarrySnapshotView.number(position.get("short_qty")) == 0) {
                continue;
            }
            positions.add(owned(position, "MANUAL"));
        }
        out.put("positions", positions);
        return out;
    }

    private static Map<String, Object> owned(Map<String, Object> position, String owner) {
        Map<String, Object> out = new LinkedHashMap<>(position);
        out.put("owner", owner);
        return out;
    }

    private Map<String, Object> strategyView(Map<String, Object> strategy,
                                             CarrySnapshotView.Snapshot snapshot) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", text(strategy.get("id")));
        out.put("name", strategy.get("name"));
        out.put("version", snapshot == null ? text(strategy.get("current_version"))
            : snapshot.version());
        out.put("currentVersion", text(strategy.get("current_version")));
        out.put("deploymentState", StrategyCenterController.runState(strategy));
        out.put("accountId", accountId(strategy));
        out.put("orsId", text(strategy.get("bound_ors_id")));
        CarryParams.CarryBlock block = CarryParams.carryBlock(text(strategy.get("config_json")));
        out.put("product", snapshot == null ? block.product() : snapshot.state().get("product"));
        out.put("productName", snapshot == null ? block.productName()
            : snapshot.state().get("productName"));
        out.put("autoQuote", snapshot == null ? block.autoQuote()
            : "AUTO_QUOTE".equals(snapshot.state().get("mode")));
        return out;
    }

    private static Map<String, Object> contractNodes(CarryParams.Draft draft) {
        Map<String, Object> contracts = new LinkedHashMap<>();
        draft.contracts().forEach((instrumentId, override) -> contracts.put(instrumentId,
            overrideNode(instrumentId, override)));
        return contracts;
    }

    private static Map<String, Object> overrideNode(String instrumentId,
                                                    CarryParams.Override override) {
        Map<String, Object> node = new LinkedHashMap<>();
        if (override.thetaVolPt() != null) node.put("thetaVolPt", override.thetaVolPt());
        if (override.bandWidthMult() != null) node.put("bandWidthMult", override.bandWidthMult());
        return node;
    }

    private Map<String, Object> draftView(Map<String, Object> row) {
        if (row == null) return null;
        int expiry = (int) CarrySnapshotView.number(row.get("expiry"));
        CarryParams.Draft draft = CarryParams.stored(expiry, text(row.get("draft_json")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("expiry", expiry);
        out.put("draftHash", draft.hash());
        out.put("pivotShiftVolPt", draft.pivotShiftVolPt());
        out.put("contracts", contractNodes(draft));
        out.put("updatedBy", text(row.get("updated_by")));
        Object updatedAt = row.get("updated_at");
        out.put("updatedAt", updatedAt instanceof Timestamp timestamp
            ? timestamp.toInstant().toString() : updatedAt);
        return out;
    }

    private Map<String, Object> draftRow(String id, int expiry) {
        for (Map<String, Object> row : mapper.listDrafts(id)) {
            if ((int) CarrySnapshotView.number(row.get("expiry")) == expiry) return row;
        }
        return null;
    }

    private CarrySnapshotView.Snapshot snapshot(String id, long now) {
        List<Map<String, Object>> rows = mapper.findState(id);
        return CarrySnapshotView.parse(rows.isEmpty() ? null : rows.get(0), now);
    }

    private Set<String> knownInstruments(String underlyingId, int expiry) {
        Set<String> out = new LinkedHashSet<>();
        if (underlyingId == null || underlyingId.isBlank()) return out;
        for (Map<String, Object> row : instruments.listInstruments()) {
            if ("OPTION".equals(text(row.get("instrument_type")))
                && underlyingId.equals(text(row.get("underlying_id")))
                && (int) CarrySnapshotView.number(row.get("expiry")) == expiry) {
                out.add(text(row.get("id")));
            }
        }
        return out;
    }

    private static String underlyingOf(Map<String, Object> strategy, int expiry) {
        return CarryParams.carryBlock(text(strategy.get("config_json"))).underlyings().get(expiry);
    }

    private static void requireConfiguredExpiry(Map<String, Object> strategy, int expiry) {
        if (!CarryParams.carryBlock(text(strategy.get("config_json"))).underlyings()
            .containsKey(expiry)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "expiry is not configured on this strategy: " + expiry);
        }
    }

    private Map<String, Object> requireCarry(String id) {
        Map<String, Object> strategy = strategies.findStrategy(id);
        if (strategy == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        if (!CarryStateController.STRATEGY_TYPE.equals(text(strategy.get("strategy_type")))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "not a volatility desk strategy: " + id);
        }
        return strategy;
    }

    private Map<String, Object> writableStrategy(String id, Authentication authentication) {
        Map<String, Object> strategy = requireCarry(id);
        access.requireTrade(AccountAccessService.username(authentication), accountId(strategy));
        return strategy;
    }

    private static String accountId(Map<String, Object> strategy) {
        return text(strategy.get("bound_account_id"));
    }

    private static void expect(Map<String, Object> body, String key, String actual) {
        if (body == null) return;
        String expected = text(body.get(key));
        if (!expected.isBlank() && !expected.equals(actual)) {
            throw conflict("expectedVersion".equals(key) ? "VERSION_CHANGED" : "DRAFT_CHANGED",
                "expectedVersion".equals(key)
                    ? "策略版本已变化（当前 " + actual + "），请重新复核" : "草稿已变化，请重新预览");
        }
    }

    private static ResponseStatusException conflict(String code, String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, code + ": " + message);
    }

    private static String sha256(String value) throws IllegalStateException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Access scope(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        String username = authentication.getName();
        boolean admin = strategies.userIsAdmin(username) > 0;
        List<String> allowed = admin ? null : strategies.allowedAccountIds(username);
        if (!admin && (allowed == null || allowed.isEmpty())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "no account permission");
        }
        return new Access(admin, allowed);
    }

    private static void checkAccount(Access scope, String accountId) {
        if (!scope.all() && (accountId == null || !scope.allowed().contains(accountId))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "account permission denied");
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private record Access(boolean all, List<String> allowed) {
        List<String> allowedAccounts() {
            return all ? null : allowed;
        }
    }
}
