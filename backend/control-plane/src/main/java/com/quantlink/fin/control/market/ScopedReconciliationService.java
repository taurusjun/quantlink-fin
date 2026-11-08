package com.quantlink.fin.control.market;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.ReconciliationMapper;
import com.quantlink.fin.control.mapper.ReconciliationStatusMapper;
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
 * Strategy-scoped local consistency. A problem in strategy A must not block
 * strategy B, even when both share an account. Results are cached in the DB so
 * the risk endpoint never performs multi-table queries on the order path.
 */
@Service
public class ScopedReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ScopedReconciliationService.class);

    public record State(boolean passed, int issueCount, List<Map<String, Object>> issues,
                        Instant lastSuccessAt, int consecutiveFailures) {
    }

    private static final int STALE_SECONDS = 15;
    private final ReconciliationMapper mapper;
    private final ReconciliationStatusMapper statusMapper;
    private final ObjectMapper json = new ObjectMapper();

    public ScopedReconciliationService(ReconciliationMapper mapper,
                                       ReconciliationStatusMapper statusMapper) {
        this.mapper = mapper;
        this.statusMapper = statusMapper;
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 1_000)
    public void refreshAll() {
        for (String strategyId : statusMapper.listStrategyIds()) {
            refresh(strategyId);
        }
    }

    public State check(String strategyId) {
        Map<String, Object> row = statusMapper.find("STRATEGY", strategyId);
        if (row == null) {
            return new State(false, 1, List.of(Map.of("type", "NO_RECONCILIATION_STATUS",
                "detail", "no reconciliation status for " + strategyId)), null, 1);
        }
        Instant updated = row.get("updated_at") instanceof java.sql.Timestamp ts
            ? ts.toInstant() : null;
        boolean stale = updated == null
            || updated.isBefore(Instant.now().minusSeconds(STALE_SECONDS));
        boolean passed = Boolean.TRUE.equals(row.get("passed")) && !stale;
        List<Map<String, Object>> issues = parseIssues(row.get("issues_json"));
        if (stale) {
            issues = new ArrayList<>(issues);
            issues.add(Map.of("type", "RECONCILIATION_STALE",
                "detail", "last update " + updated));
        }
        Instant lastSuccess = row.get("last_success_at") instanceof java.sql.Timestamp ts
            ? ts.toInstant() : null;
        int failures = row.get("consecutive_failures") instanceof Number n ? n.intValue() : 0;
        return new State(passed, issues.size(), issues, lastSuccess, failures);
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
                Map<String, Object> issue = new LinkedHashMap<>();
                issue.put("type", "STRATEGY_POSITION_MISMATCH");
                issue.put("instrumentId", instrument);
                issue.put("detail", "strategy position=" + positionNet + " trades=" + net);
                issue.put("severity", "P1");
                issues.add(issue);
            }
        }
        for (Map<String, Object> order : mapper.listStrategyFilledWithoutTrade(strategyId)) {
            Map<String, Object> issue = new LinkedHashMap<>();
            issue.put("type", "STRATEGY_FILLED_WITHOUT_TRADE");
            issue.put("instrumentId", order.get("instrument_id"));
            issue.put("detail", "order " + order.get("client_order_id")
                + " FILLED without trade after grace period");
            issue.put("severity", "P1");
            issues.add(issue);
        }
        try {
            statusMapper.upsert("STRATEGY", strategyId, issues.isEmpty(), issues.size(),
                json.writeValueAsString(issues));
        } catch (Exception ex) {
            log.error("[reconciliation] upsert failed for " + strategyId
                + ": " + ex.getMessage());
        }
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
