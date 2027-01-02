package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.CloseSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Captures immutable close snapshots for accounts, strategies and Pair
 * daily_init state, then validates account == strategy + manual + unassigned.
 *
 * <p>The caller is responsible for invoking this only after the CTP position
 * query and the execution consumer are drained. This service never opens a CTP
 * session and never mutates positions/trades.</p>
 */
@Service
public class CloseSnapshotService {
    private static final Logger log = LoggerFactory.getLogger(CloseSnapshotService.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    public record Request(LocalDate tradingDay,
                          String sessionType,
                          String runKey,
                          String source,
                          Instant cutoffAt,
                          Instant sourceObservedAt) {
    }

    private final CloseSnapshotMapper mapper;
    private final ObjectMapper json = new ObjectMapper();

    public CloseSnapshotService(CloseSnapshotMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public Instant latestRunCutoff() {
        return mapper.latestRunCutoff();
    }

    public Map<String, Object> capture(Request request) {
        LocalDate tradingDay = request.tradingDay() == null
            ? LocalDate.now(ZONE) : request.tradingDay();
        String sessionType = normalizeSession(request.sessionType());
        String source = blank(request.source()) ? "MANUAL" : request.source().trim();
        Instant cutoff = request.cutoffAt() == null ? Instant.now() : request.cutoffAt();
        String runKey = blank(request.runKey())
            ? tradingDay + ":" + sessionType + ":" + cutoff.getEpochSecond()
            : request.runKey().trim();

        Map<String, Object> existing = mapper.findRunByKey(tradingDay, sessionType, runKey);
        if (existing != null) {
            return result(existing, true);
        }

        String runId = UUID.randomUUID().toString();
        mapper.insertRun(runId, tradingDay, sessionType, runKey, "SNAPSHOTTING",
            cutoff, source);

        List<PositionView> accountPositions = positions(mapper.listAccountPositions());
        List<PositionView> strategyPositions = positions(mapper.listStrategyPositions());
        List<PositionView> manualPositions = positions(mapper.listManualPositions());
        Map<String, DeploymentView> deployments = deployments();
        Map<String, String> currentVersions = currentVersions();

        Instant observed = request.sourceObservedAt() == null ? cutoff : request.sourceObservedAt();
        List<Map<String, Object>> issues = new ArrayList<>();
        boolean blocking = false;
        if (observed.isBefore(cutoff)) {
            blocking = true;
            issues.add(issue("SOURCE_DATA_STALE", "",
                "source_observed_at=" + observed + " cutoff_at=" + cutoff));
        }
        if ("AUTO_CLOSE".equals(source)) {
            Instant latest = mapper.latestPositionSnapshotAt();
            if (latest == null || latest.isBefore(cutoff.minusSeconds(180))) {
                blocking = true;
                issues.add(issue("POSITION_QUERY_STALE", "",
                    "latest CTP/venue position snapshot=" + latest
                        + " cutoff_at=" + cutoff));
            }
        }

        Map<String, List<PositionView>> accounts = group(accountPositions, PositionView::accountId);
        Map<String, List<PositionView>> strategies = group(strategyPositions, PositionView::strategyId);
        Map<String, List<PositionView>> manuals = group(manualPositions, PositionView::bookId);

        int snapshotCount = 0;
        for (String account : mapper.listTradingAccounts()) {
            List<PositionView> rows = accounts.getOrDefault(account, List.of());
            if (rows.isEmpty()) continue;
            snapshotCount += insertSnapshot(runId, "ACCOUNT", account, account,
                null, null, null, null, source, cutoff, observed, rows);
        }
        for (Map.Entry<String, List<PositionView>> entry : strategies.entrySet()) {
            List<PositionView> rows = entry.getValue();
            if (rows.isEmpty()) continue;
            String strategyId = entry.getKey();
            DeploymentView deployment = deployments.get(strategyId);
            String version = deployment == null
                ? currentVersions.getOrDefault(strategyId, "v0.1.0")
                : deployment.version();
            snapshotCount += insertSnapshot(runId, "STRATEGY", strategyId,
                rows.get(0).accountId(), version,
                deployment == null ? null : deployment.deploymentId(),
                deployment == null ? null : deployment.generation(),
                deployment == null ? null : deployment.configHash(),
                source, cutoff, observed, rows);
        }
        for (Map.Entry<String, List<PositionView>> entry : manuals.entrySet()) {
            List<PositionView> rows = entry.getValue();
            if (rows.isEmpty()) continue;
            snapshotCount += insertSnapshot(runId, "MANUAL", entry.getKey(),
                rows.get(0).accountId(), null, null, null, null,
                source, cutoff, observed, rows);
        }

        List<Map<String, Object>> dailyStates = mapper.listDailyStates();
        Set<String> dailyStateIds = new HashSet<>();
        for (Map<String, Object> daily : dailyStates) {
            dailyStateIds.add(text(daily.get("strategy_id")));
            String strategyId = text(daily.get("strategy_id"));
            DeploymentView deployment = deployments.get(strategyId);
            String version = deployment == null
                ? currentVersions.getOrDefault(strategyId, "v0.1.0")
                : deployment.version();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("snapshotId", UUID.randomUUID().toString());
            row.put("runId", runId);
            row.put("strategyId", strategyId);
            row.put("strategyVersion", version);
            row.put("deploymentId", deployment == null ? null : deployment.deploymentId());
            row.put("deploymentGeneration", deployment == null ? null : deployment.generation());
            row.put("configHash", deployment == null ? null : deployment.configHash());
            row.put("tradingDay", tradingDay);
            row.put("sessionType", sessionType);
            row.put("avgPx", number(daily.get("avg_px")));
            row.put("ytd1", integer(daily.get("ytd1")));
            row.put("today1", integer(daily.get("today1")));
            row.put("ytd2", integer(daily.get("ytd2")));
            row.put("px1", number(daily.get("px1")));
            row.put("px2", number(daily.get("px2")));
            row.put("maxPnl", number(daily.get("max_pnl")));
            row.put("pnl", number(daily.get("pnl")));
            row.put("strategySavedAt", instant(daily.get("strategy_saved_at")));
            row.put("source", "DAILY_STATE");
            row.put("asOf", cutoff);
            mapper.insertDailyInit(row);
            Instant saved = instant(daily.get("strategy_saved_at"));
            if (saved != null && saved.isBefore(cutoff.minusSeconds(120))) {
                issues.add(issue("STRATEGY_DAILY_STATE_STALE", strategyId,
                    "strategy_saved_at=" + saved + " cutoff_at=" + cutoff));
            }
        }

        for (Map<String, Object> pair : mapper.listPairStrategies()) {
            String strategyId = text(pair.get("strategy_id"));
            if (!dailyStateIds.contains(strategyId)) {
                issues.add(issue("STRATEGY_DAILY_STATE_MISSING", strategyId,
                    "active futures_pair strategy has no daily_state row"));
            }
        }

        // The difference is explicitly stored as UNASSIGNED; it is never folded
        // into a strategy position.
        Map<String, Map<String, PositionView>> allocation = new HashMap<>();
        for (PositionView row : strategyPositions) {
            merge(allocation, row);
        }
        for (PositionView row : manualPositions) {
            merge(allocation, row);
        }
        Set<String> accountInstruments = new LinkedHashSet<>();
        for (PositionView row : accountPositions) {
            accountInstruments.add(key(row.accountId(), row.instrumentId(), row.exchange()));
        }
        for (PositionView row : strategyPositions) {
            accountInstruments.add(key(row.accountId(), row.instrumentId(), row.exchange()));
        }
        for (PositionView row : manualPositions) {
            accountInstruments.add(key(row.accountId(), row.instrumentId(), row.exchange()));
        }

        Map<String, List<PositionView>> unassigned = new LinkedHashMap<>();
        for (String key : accountInstruments) {
            String[] parts = key.split("\\u0000", -1);
            String account = parts[0];
            String instrument = parts[1];
            String exchange = parts.length > 2 ? parts[2] : "";
            int accountLong = 0;
            int accountShort = 0;
            for (PositionView row : accountPositions) {
                if (row.accountId().equals(account) && row.instrumentId().equals(instrument)
                    && row.exchange().equals(exchange)) {
                    accountLong += row.longQty();
                    accountShort += row.shortQty();
                }
            }
            PositionView allocated = allocation.getOrDefault(account, Map.of())
                .get(key(account, instrument, exchange));
            int allocatedLong = allocated == null ? 0 : allocated.longQty();
            int allocatedShort = allocated == null ? 0 : allocated.shortQty();
            int diffLong = accountLong - allocatedLong;
            int diffShort = accountShort - allocatedShort;
            if (diffLong == 0 && diffShort == 0) continue;
            // Positive differences are explicitly owned by UNASSIGNED. A negative
            // difference means the strategy/manual allocation exceeds the venue
            // position, which cannot be made consistent by adding a bucket.
            if (diffLong < 0 || diffShort < 0) {
                blocking = true;
                issues.add(issue("POSITION_ALLOCATION_NEGATIVE", account + "/" + instrument,
                    "accountLong=" + accountLong + " strategyManualLong=" + allocatedLong
                        + " accountShort=" + accountShort + " strategyManualShort=" + allocatedShort));
            } else {
                issues.add(issue("POSITION_UNASSIGNED", account + "/" + instrument,
                    "unassignedLong=" + diffLong + " unassignedShort=" + diffShort));
            }
            PositionView diff = new PositionView(account, "", "", instrument, exchange,
                0, 0, 0, 0, Math.max(0, diffLong), Math.max(0, diffShort), 0);
            unassigned.computeIfAbsent(account, ignored -> new ArrayList<>()).add(diff);
        }
        for (Map.Entry<String, List<PositionView>> entry : unassigned.entrySet()) {
            snapshotCount += insertSnapshot(runId, "UNASSIGNED", entry.getKey(),
                entry.getKey(), null, null, null, null,
                source, cutoff, observed, entry.getValue());
        }

        String status = blocking ? "MISMATCH"
            : (!unassigned.isEmpty() ? "READY_WITH_UNASSIGNED"
                : (issues.isEmpty() ? "READY" : "READY_WITH_WARNINGS"));
        String issuesJson;
        try {
            issuesJson = json.writeValueAsString(issues);
        } catch (Exception ex) {
            issuesJson = "[]";
        }
        mapper.finishRun(runId, status, issues.size(), issuesJson);
        if (!blocking) {
            writeBaselines(runId, cutoff, source);
        }
        log.info("close snapshot run={} day={} session={} status={} snapshots={} issues={}",
            runId, tradingDay, sessionType, status, snapshotCount, issues.size(), QuantLinkLog.event("fin.control.market_data.close_snapshot_service"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", runId);
        result.put("tradingDay", tradingDay.toString());
        result.put("sessionType", sessionType);
        result.put("status", status);
        result.put("snapshotCount", snapshotCount);
        result.put("issueCount", issues.size());
        result.put("duplicate", false);
        return result;
    }

    private int insertSnapshot(String runId, String scopeType, String scopeId,
                               String accountId, String strategyVersion, Long deploymentId,
                               Long deploymentGeneration, String configHash,
                               String source, Instant cutoff, Instant observed,
                               List<PositionView> rows) {
        String snapshotId = UUID.randomUUID().toString();
        int totalLong = 0;
        int totalShort = 0;
        for (PositionView row : rows) {
            totalLong += row.longQty();
            totalShort += row.shortQty();
        }
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("snapshotId", snapshotId);
        header.put("runId", runId);
        header.put("scopeType", scopeType);
        header.put("scopeId", scopeId);
        header.put("accountId", accountId);
        header.put("strategyVersion", strategyVersion);
        header.put("deploymentId", deploymentId);
        header.put("deploymentGeneration", deploymentGeneration);
        header.put("configHash", configHash);
        header.put("source", source);
        header.put("asOf", cutoff);
        header.put("sourceObservedAt", observed);
        header.put("totalLong", totalLong);
        header.put("totalShort", totalShort);
        header.put("status", "OK");
        mapper.insertSnapshot(header);
        for (PositionView row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("instrumentId", row.instrumentId());
            item.put("exchange", row.exchange());
            item.put("todayLong", row.todayLong());
            item.put("todayShort", row.todayShort());
            item.put("yesterdayLong", row.yesterdayLong());
            item.put("yesterdayShort", row.yesterdayShort());
            item.put("longQty", row.longQty());
            item.put("shortQty", row.shortQty());
            item.put("avgPrice", row.avgPrice());
            mapper.insertItem(snapshotId, item);
        }
        return 1;
    }

    private void writeBaselines(String runId, Instant cutoff, String source) {
        for (Map<String, Object> snapshot : mapper.listSnapshots(runId)) {
            String scopeType = text(snapshot.get("scope_type"));
            if (!"ACCOUNT".equals(scopeType) && !"STRATEGY".equals(scopeType)) continue;
            String scopeId = text(snapshot.get("scope_id"));
            String snapshotId = text(snapshot.get("snapshot_id"));
            mapper.closeOpenBaselines(scopeType, scopeId, cutoff);
            for (Map<String, Object> item : mapper.listItems(snapshotId)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("baselineId", UUID.randomUUID().toString());
                row.put("scopeType", scopeType);
                row.put("scopeId", scopeId);
                row.put("instrumentId", text(item.get("instrument_id")));
                row.put("snapshotId", snapshotId);
                row.put("asOf", cutoff);
                row.put("effectiveFrom", cutoff);
                row.put("source", source);
                mapper.insertBaseline(row);
            }
        }
    }

    private Map<String, DeploymentView> deployments() {
        Map<String, DeploymentView> out = new HashMap<>();
        for (Map<String, Object> row : mapper.listActiveDeployments()) {
            String id = text(row.get("strategy_id"));
            if (id.isBlank()) continue;
            out.put(id, new DeploymentView(
                longValue(row.get("deployment_id")),
                text(row.get("strategy_version")),
                longValue(row.get("generation")),
                text(row.get("config_hash"))));
        }
        return out;
    }

    private Map<String, String> currentVersions() {
        Map<String, String> out = new HashMap<>();
        for (Map<String, Object> row : mapper.listStrategyVersions()) {
            String id = text(row.get("strategy_id"));
            String version = blank(text(row.get("current_version")))
                ? text(row.get("version")) : text(row.get("current_version"));
            if (!id.isBlank()) out.put(id, version);
        }
        return out;
    }

    private static Map<String, List<PositionView>> group(List<PositionView> rows,
                                                         Function<PositionView, String> key) {
        Map<String, List<PositionView>> out = new LinkedHashMap<>();
        for (PositionView row : rows) {
            String value = key.apply(row);
            if (value == null || value.isBlank()) continue;
            out.computeIfAbsent(value, ignored -> new ArrayList<>()).add(row);
        }
        return out;
    }

    private static void merge(Map<String, Map<String, PositionView>> allocation,
                              PositionView row) {
        Map<String, PositionView> byKey = allocation.computeIfAbsent(
            row.accountId(), ignored -> new HashMap<>());
        String key = key(row.accountId(), row.instrumentId(), row.exchange());
        PositionView current = byKey.get(key);
        int longQty = (current == null ? 0 : current.longQty()) + row.longQty();
        int shortQty = (current == null ? 0 : current.shortQty()) + row.shortQty();
        byKey.put(key, new PositionView(row.accountId(), "", "", row.instrumentId(),
            row.exchange(), 0, 0, 0, 0, longQty, shortQty, 0));
    }

    private static String key(String account, String instrument, String exchange) {
        return account + "\u0000" + instrument + "\u0000" + exchange;
    }

    private static List<PositionView> positions(List<Map<String, Object>> rows) {
        List<PositionView> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(new PositionView(
                text(row.get("account_id")), text(row.get("strategy_id")),
                text(row.get("book_id")), text(row.get("instrument_id")),
                text(row.get("exchange")), integer(row.get("today_long")),
                integer(row.get("today_short")), integer(row.get("yesterday_long")),
                integer(row.get("yesterday_short")), integer(row.get("long_qty")),
                integer(row.get("short_qty")), number(row.get("avg_price"))));
        }
        return out;
    }

    private static Map<String, Object> issue(String type, String target, String detail) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.put("target", target);
        out.put("detail", detail);
        out.put("severity", "P1");
        return out;
    }

    private static Map<String, Object> result(Map<String, Object> run, boolean duplicate) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runId", run.get("run_id"));
        out.put("tradingDay", String.valueOf(run.get("trading_day")));
        out.put("sessionType", run.get("session_type"));
        out.put("status", run.get("status"));
        out.put("issueCount", run.get("issue_count"));
        out.put("duplicate", duplicate);
        return out;
    }

    private static String normalizeSession(String value) {
        return "NIGHT".equalsIgnoreCase(value) ? "NIGHT" : "DAY";
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static long longValue(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static Instant instant(Object value) {
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        if (value instanceof OffsetDateTime odt) return odt.toInstant();
        if (value instanceof Instant instant) return instant;
        return null;
    }

    private record PositionView(String accountId, String strategyId, String bookId,
                                String instrumentId, String exchange,
                                int todayLong, int todayShort, int yesterdayLong,
                                int yesterdayShort, int longQty, int shortQty,
                                double avgPrice) {
    }

    private record DeploymentView(long deploymentId, String version, long generation,
                                  String configHash) {
    }
}
