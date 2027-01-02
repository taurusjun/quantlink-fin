package com.quantlink.fin.control.api;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.fin.control.mapper.ApiMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.security.Principal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ApiController {
    private static final String[] INSTRUMENT_COLUMNS = {
        "id", "exchange", "product", "instrument_type", "underlying_id", "expiry", "strike", "call_put",
        "multiplier", "tick_size", "lot_size", "active"
    };
    private static final String[] STRATEGY_COLUMNS = {
        "id", "name", "strategy_type", "status", "version", "config_json", "target",
        "deployment_status", "deployment_id", "target_ors_id", "actual_state", "last_mode",
        "pnl", "position_qty", "open_orders", "new_alerts", "runtime_status", "last_heartbeat",
        "created_at"
    };
    private static final String[] AUDIT_COLUMNS = {
        "actor", "action", "target", "payload_json", "created_at"
    };

    private final ApiMapper mapper;

    public ApiController(ApiMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP",
            "service", "quantlink-fin-control-plane",
            "deployEnv", DeployEnvironment.current().id(),
            "time", Instant.now().toString()
        );
    }

    @GetMapping("/me")
    public Map<String, Object> me(Principal principal) {
        if (principal == null) {
            return Map.of("username", "anonymous", "role", "VIEWER", "canTrade", false);
        }
        Map<String, Object> row = mapper.findActiveUser(principal.getName());
        if (row == null) {
            return Map.of("username", principal.getName(), "role", "VIEWER", "canTrade", false);
        }
        String role = String.valueOf(row.get("role")).replace("ROLE_", "").toUpperCase();
        boolean canTrade = "ADMIN".equals(role) || "TRADER".equals(role);
        return Map.of("username", principal.getName(), "role", role, "canTrade", canTrade);
    }

    public record PreferencesRequest(String preferredOrsId, String preferredAccountId) {
    }

    @GetMapping("/me/preferences")
    public Map<String, Object> preferences(Principal principal) {
        if (principal == null) return Map.of("preferredOrsId", "");
        Map<String, Object> row = mapper.findPreferences(principal.getName());
        String preferred = row == null || row.get("preferred_ors_id") == null
            ? "" : String.valueOf(row.get("preferred_ors_id"));
        String account = row == null || row.get("preferred_account_id") == null
            ? "" : String.valueOf(row.get("preferred_account_id"));
        return Map.of("preferredOrsId", preferred, "preferredAccountId", account);
    }

    @PutMapping("/me/preferences")
    public Map<String, Object> updatePreferences(@RequestBody PreferencesRequest request, Principal principal) {
        if (principal != null) {
            mapper.updatePreferences(principal.getName(), request.preferredOrsId(), request.preferredAccountId());
        }
        return Map.of("preferredOrsId", request.preferredOrsId() == null ? "" : request.preferredOrsId(),
            "preferredAccountId", request.preferredAccountId() == null ? "" : request.preferredAccountId());
    }

    @GetMapping("/instruments")
    public List<Map<String, Object>> instruments() {
        return withResponseColumns(mapper.listInstruments(), INSTRUMENT_COLUMNS);
    }

    @GetMapping("/instrument-sessions")
    public List<Map<String, Object>> instrumentSessions() {
        return mapper.listInstrumentSessions();
    }

    @GetMapping("/accounts")
    public List<Map<String, Object>> accounts() {
        return mapper.listAccounts();
    }

    @GetMapping("/positions")
    public List<Map<String, Object>> positions() {
        return mapper.listPositions();
    }

    @GetMapping("/orders")
    public List<Map<String, Object>> orders() {
        return mapper.listOrders();
    }


    @GetMapping("/orders/page")
    public Map<String, Object> ordersPage(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(defaultValue = "ALL") String status,
                                          @RequestParam(required = false) Long startMs,
                                          @RequestParam(required = false) Long endMs,
                                          @RequestParam(required = false) String accountId,
                                          @RequestParam(required = false) String strategyId) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(1, page);
        String normalized = status == null ? "ALL" : status.toUpperCase();
        String accountFilter = accountId == null || accountId.isBlank() ? null : accountId;
        String strategyFilter = strategyId == null || strategyId.isBlank() ? null : strategyId;
        Timestamp startTs = startMs == null ? null : new Timestamp(startMs);
        Timestamp endTs = endMs == null ? null : new Timestamp(endMs);

        Map<String, Object> counts = mapper.orderCounts(startTs, endTs, accountFilter, strategyFilter);
        long total = mapper.countOrders(normalized, startTs, endTs, accountFilter, strategyFilter);
        List<Map<String, Object>> items = mapper.pageOrders(normalized, startTs, endTs, accountFilter,
            strategyFilter, safeSize, (safePage - 1) * safeSize);
        return Map.of("items", items, "total", total, "page", safePage,
            "size", safeSize, "status", normalized, "counts", counts,
            "asOf", java.time.Instant.now().toString());
    }

    @GetMapping("/trades/page")
    public Map<String, Object> tradesPage(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(required = false) Long startMs,
                                          @RequestParam(required = false) Long endMs,
                                          @RequestParam(required = false) String accountId,
                                          @RequestParam(required = false) String strategyId,
                                          @RequestParam(required = false) Long clientOrderId) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(1, page);
        Timestamp startTs = startMs == null ? null : new Timestamp(startMs);
        Timestamp endTs = endMs == null ? null : new Timestamp(endMs);
        String account = accountId == null || accountId.isBlank() ? null : accountId;
        String strategy = strategyId == null || strategyId.isBlank() ? null : strategyId;
        long total = mapper.countTrades(startTs, endTs, account, strategy, clientOrderId);
        List<Map<String, Object>> items = mapper.pageTrades(startTs, endTs, account, strategy,
            clientOrderId, safeSize, (safePage - 1) * safeSize);
        return Map.of("items", items, "total", total, "page", safePage, "size", safeSize,
            "asOf", java.time.Instant.now().toString());
    }

    @GetMapping("/strategies")
    public List<Map<String, Object>> strategies() {
        return withResponseColumns(mapper.listStrategies(), STRATEGY_COLUMNS);
    }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit() {
        return withResponseColumns(mapper.recentAudit(), AUDIT_COLUMNS);
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> {
            Map<String, Object> ordered = new LinkedHashMap<>();
            for (String column : columns) {
                ordered.put(column, row.get(column));
            }
            return ordered;
        }).toList();
    }
}
