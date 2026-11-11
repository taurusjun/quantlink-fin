package com.quantlink.fin.control.market;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

import com.quantlink.fin.control.mapper.StrategyDailyStateMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Replaces the handwritten daily_init file. After the day session, persist the
 * pair state and leg positions into strategy_daily_state. The next startup reads
 * avgPx from this table through the runtime config endpoint.
 */
@Service
public class PairDailyStateService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final StrategyDailyStateMapper mapper;
    private final TradingCalendarService calendar;

    public PairDailyStateService(StrategyDailyStateMapper mapper, TradingCalendarService calendar) {
        this.mapper = mapper;
        this.calendar = calendar;
    }

    @Scheduled(cron = "0 5 15 * * MON-FRI", zone = "Asia/Shanghai")
    public void snapshotAfterDaySession() {
        if (!calendar.status().todayTradingDay()) {
            return;
        }
        snapshotAll();
    }

    public int snapshotAll() {
        List<Map<String, Object>> rows = mapper.listPairSnapshots();
        int count = 0;
        for (Map<String, Object> row : rows) {
            snapshot(row);
            count++;
        }
        return count;
    }

    public Map<String, Object> snapshot(String strategyId) {
        Map<String, Object> row = mapper.findPairSnapshot(strategyId);
        if (row == null) {
            return Map.of("snapshot", 0, "strategyId", strategyId);
        }
        snapshot(row);
        return Map.of("snapshot", 1, "strategyId", strategyId);
    }

    private void snapshot(Map<String, Object> row) {
        String strategyId = String.valueOf(row.get("strategy_id"));
        String leg1 = String.valueOf(row.get("leg1"));
        String leg2 = String.valueOf(row.get("leg2"));
        String accountId = row.get("account_id") == null ? "" : String.valueOf(row.get("account_id"));
        double avgPx = jsonNumber(row.get("state_json"), "avgSpread");
        double px1 = jsonNumber(row.get("state_json"), "leg1Bid");
        double px2 = jsonNumber(row.get("state_json"), "leg2Bid");
        int[] p1 = position(accountId, leg1);
        int[] p2 = position(accountId, leg2);

        Map<String, Object> deployment = mapper.findDeployment(strategyId);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("strategyId", strategyId);
        values.put("tradeDate", LocalDate.now(ZONE).toString());
        values.put("strategyVersion", deployment == null ? "v0.1.0"
            : deployment.get("strategy_version"));
        values.put("deploymentId", deployment == null ? null : deployment.get("deployment_id"));
        values.put("deploymentGeneration", deployment == null ? null : deployment.get("generation"));
        values.put("configHash", deployment == null ? null : deployment.get("config_hash"));
        values.put("avgPx", avgPx);
        values.put("ytd1", p1[1]);
        values.put("today1", p1[0]);
        values.put("ytd2", p2[1]);
        values.put("px1", px1);
        values.put("px2", px2);
        values.put("maxPnl", 0);
        values.put("pnl", 0);
        mapper.upsert(values);
    }

    private int[] position(String accountId, String instrumentId) {
        if (accountId.isBlank()) return new int[]{0, 0};
        Map<String, Object> row = mapper.findNetPosition(accountId, instrumentId);
        if (row == null) return new int[]{0, 0};
        return new int[]{intValue(row.get("today_net")), intValue(row.get("yesterday_net"))};
    }

    private static int intValue(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static double jsonNumber(Object json, String key) {
        if (json == null) return 0;
        String text = String.valueOf(json);
        Matcher matcher = Pattern.compile(
            "\\\"" + key + "\\\"\\s*:\\s*(-?[0-9.]+)").matcher(text);
        return matcher.find() ? Double.parseDouble(matcher.group(1)) : 0;
    }
}
