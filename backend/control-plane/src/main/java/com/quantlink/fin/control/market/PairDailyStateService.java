package com.quantlink.fin.control.market;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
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

    private final JdbcTemplate jdbc;
    private final TradingCalendarService calendar;

    public PairDailyStateService(JdbcTemplate jdbc, TradingCalendarService calendar) {
        this.jdbc = jdbc;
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
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT p.strategy_id, p.ors_id, p.state_json,
                   c.leg1, c.leg2,
                   o.account_id
            FROM pair_state p
            JOIN strategy_pair_configs c ON c.strategy_id = p.strategy_id
            LEFT JOIN ors_instances o ON o.ors_id = p.ors_id
            """);
        int count = 0;
        for (Map<String, Object> row : rows) {
            snapshot(row);
            count++;
        }
        return count;
    }

    public Map<String, Object> snapshot(String strategyId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT p.strategy_id, p.ors_id, p.state_json,
                   c.leg1, c.leg2, o.account_id
            FROM pair_state p
            JOIN strategy_pair_configs c ON c.strategy_id = p.strategy_id
            LEFT JOIN ors_instances o ON o.ors_id = p.ors_id
            WHERE p.strategy_id = ?
            """, strategyId);
        if (rows.isEmpty()) {
            return Map.of("snapshot", 0, "strategyId", strategyId);
        }
        snapshot(rows.get(0));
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
        jdbc.update("""
            INSERT INTO strategy_daily_state
                (strategy_id, trade_date, avg_px, ytd1, today1, ytd2, px1, px2, max_pnl, pnl, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, now())
            ON CONFLICT (strategy_id) DO UPDATE SET
                trade_date = EXCLUDED.trade_date, avg_px = EXCLUDED.avg_px,
                ytd1 = EXCLUDED.ytd1, today1 = EXCLUDED.today1, ytd2 = EXCLUDED.ytd2,
                px1 = EXCLUDED.px1, px2 = EXCLUDED.px2, updated_at = now()
            """, strategyId, LocalDate.now(ZONE), avgPx,
            p1[1], p1[0], p2[1], px1, px2);
    }

    private int[] position(String accountId, String instrumentId) {
        if (accountId.isBlank()) return new int[]{0, 0};
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT COALESCE(today_long, 0) - COALESCE(today_short, 0) AS today_net,
                   COALESCE(yesterday_long, 0) - COALESCE(yesterday_short, 0) AS yesterday_net
            FROM positions WHERE account_id = ? AND instrument_id = ?
            """, accountId, instrumentId);
        if (rows.isEmpty()) return new int[]{0, 0};
        return new int[]{
            ((Number) rows.get(0).get("today_net")).intValue(),
            ((Number) rows.get(0).get("yesterday_net")).intValue()
        };
    }

    private static double jsonNumber(Object json, String key) {
        if (json == null) return 0;
        String text = String.valueOf(json);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
            "\\\"" + key + "\\\"\\s*:\\s*(-?[0-9.]+)").matcher(text);
        return matcher.find() ? Double.parseDouble(matcher.group(1)) : 0;
    }
}
