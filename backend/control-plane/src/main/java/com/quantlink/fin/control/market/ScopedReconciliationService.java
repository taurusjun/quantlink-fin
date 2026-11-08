package com.quantlink.fin.control.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.ReconciliationMapper;
import com.quantlink.fin.control.mapper.ReconciliationStatusMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Local consistency checks at two scopes:
 * STRATEGY - strategy_positions vs strategy trades.
 * ACCOUNT  - account positions vs account trades.
 *
 * Results are cached in the DB so the risk endpoint never performs multi-table
 * queries on the order path. A transient mismatch is tolerated for a small
 * number of consecutive refresh cycles.
 */
@Service
public class ScopedReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ScopedReconciliationService.class);
    private static final int STALE_SECONDS = 15;

    public record State(boolean passed, int issueCount, List<Map<String, Object>> issues,
                        Instant lastSuccessAt, int consecutiveFailures) {
    }

    private final ReconciliationMapper mapper;
    private final ReconciliationStatusMapper statusMapper;
    private final ObjectMapper json = new ObjectMapper();
    private final int graceCycles;

    public ScopedReconciliationService(
        ReconciliationMapper mapper,
        ReconciliationStatusMapper statusMapper,
        @Value("${qf.recon.grace-cycles:2}") int graceCycles) {
        this.mapper = mapper;
        this.statusMapper = statusMapper;
        this.graceCycles = Math.max(1, graceCycles);
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 1_000)
    public void refreshAll() {
        for (String strategyId : statusMapper.listStrategyIds()) {
            refresh(strategyId);
        }
        for (String accountId : mapper.listTradingAccountIds()) {
            refreshAccount(accountId);
        }
    }

    public State check(String strategyId) {
        return readState("STRATEGY", strategyId);
    }

    public State checkAccount(String accountId) {
        if (accountId == null || accountId.isBlank()) return null;
        return readState("ACCOUNT", accountId);
    }

    private State readState(String scopeType, String scopeId) {
        Map<String, Object> row = statusMapper.find(scopeType, scopeId);
        if (row == null) {
            return new State(false, 1, List.of(Map.of("type", "NO_RECONCILIATION_STATUS",
                "detail", "no reconciliation status for " + scopeType + ":" + scopeId)), null, 1);
        }
        Instant updated = row.get("updated_at") instanceof java.sql.Timestamp ts
            ? ts.toInstant() : null;
        boolean stale = updated == null
            || updated.isBefore(Instant.now().minusSeconds(STALE_SECONDS));
        boolean rawPassed = Boolean.TRUE.equals(row.get("passed")) && !stale;
        List<Map<String, Object>> issues = parseIssues(row.get("issues_json"));
        if (stale) {
            issues = new ArrayList<>(issues);
            issues.add(Map.of("type", "RECONCILIATION_STALE",
                "detail", "last update " + updated));
        }
        Instant lastSuccess = row.get("last_success_at") instanceof java.sql.Timestamp ts
            ? ts.toInstant() : null;
        int failures = row.get("consecutive_failures") instanceof Number n ? n.intValue() : 0;
        boolean gracePassed = !rawPassed && failures > 0 && failures < graceCycles
            && lastSuccess != null;
        return new State(rawPassed || gracePassed, issues.size(), issues, lastSuccess, failures);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void refresh(String strategyId) {
        List<Map<String, Object>> issues = new ArrayList<>();
        for (Map<String, Object> position : mapper.listStrategyPositionNets(strategyId)) {
            String instrument = String.valueOf(position.get("instrument_id"));
            int positionNet = intValue(position.get("long_qty"))
                - intValue(position.get("short_qty"));
            Integer tradeNet = mapper.sumStrategyTradeNet(strategyId, instrument);
            int net = tradeNet == null ? 0 : tradeNet;
            if (positionNet != net) {
                issues.add(issue("STRATEGY_POSITION_MISMATCH", instrument,
                    "strategy position=" + positionNet + " trades=" + net));
            }
        }
        for (Map<String, Object> order : mapper.listStrategyFilledWithoutTrade(strategyId)) {
            issues.add(issue("STRATEGY_FILLED_WITHOUT_TRADE",
                String.valueOf(order.get("instrument_id")),
                "order " + order.get("client_order_id")
                    + " FILLED without trade after grace period"));
        }
        writeResult("STRATEGY", strategyId, issues);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void refreshAccount(String accountId) {
        List<Map<String, Object>> issues = new ArrayList<>();
        for (Map<String, Object> position : mapper.listAccountPositionNets(accountId)) {
            String instrument = String.valueOf(position.get("instrument_id"));
            int positionNet = intValue(position.get("long_qty"))
                - intValue(position.get("short_qty"));
            Integer tradeNet = mapper.sumAccountTradeNet(accountId, instrument);
            int net = tradeNet == null ? 0 : tradeNet;
            if (positionNet != net) {
                issues.add(issue("ACCOUNT_POSITION_MISMATCH", instrument,
                    "account position=" + positionNet + " trades=" + net));
            }
        }
        for (Map<String, Object> order : mapper.listAccountFilledWithoutTrade(accountId)) {
            issues.add(issue("ACCOUNT_FILLED_WITHOUT_TRADE",
                String.valueOf(order.get("instrument_id")),
                "order " + order.get("client_order_id")
                    + " FILLED without trade after grace period"));
        }
        writeResult("ACCOUNT", accountId, issues);
    }

    private void writeResult(String scopeType, String scopeId,
                             List<Map<String, Object>> issues) {
        try {
            String issuesJson = json.writeValueAsString(issues);
            Map<String, Object> before = statusMapper.find(scopeType, scopeId);
            boolean beforePassed = before == null
                || Boolean.TRUE.equals(before.get("passed"));
            statusMapper.upsert(scopeType, scopeId, issues.isEmpty(), issues.size(), issuesJson);
            if (!issues.isEmpty() || beforePassed != issues.isEmpty()) {
                statusMapper.insertRun(scopeType, scopeId, issues.isEmpty(),
                    issues.size(), issuesJson);
            }
        } catch (Exception ex) {
            log.error("[reconciliation] write failed for " + scopeType + ":" + scopeId
                + ": " + ex.getMessage());
        }
    }

    private static Map<String, Object> issue(String type, String instrument, String detail) {
        Map<String, Object> issue = new LinkedHashMap<>();
        issue.put("type", type);
        issue.put("instrumentId", instrument);
        issue.put("detail", detail);
        issue.put("severity", "P1");
        return issue;
    }

    private List<Map<String, Object>> parseIssues(Object value) {
        if (value == null) return List.of();
        try {
            return json.readValue(String.valueOf(value),
                new com.fasterxml.jackson.core.type.TypeReference<>() { });
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
