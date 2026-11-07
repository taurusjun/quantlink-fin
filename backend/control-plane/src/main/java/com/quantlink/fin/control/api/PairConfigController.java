package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.PairDailyStateService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class PairConfigController {
    private final JdbcTemplate jdbc;
    private final PairDailyStateService dailyStateService;

    public PairConfigController(JdbcTemplate jdbc, PairDailyStateService dailyStateService) {
        this.jdbc = jdbc;
        this.dailyStateService = dailyStateService;
    }

    @GetMapping("/strategies/{id}/pair-config")
    public Map<String, Object> get(@PathVariable String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT c.strategy_id, c.leg1, c.leg2, c.price_ratio, c.tick_size, c.alpha,
                   c.avg_spread_away, c.entry_spread, c.exit_spread, c.remove_spread,
                   c.max_pair_position, c.hedge_timeout_millis, c.cooldown_millis,
                   c.advanced_json::text AS advanced_json, c.updated_at
            FROM strategy_pair_configs c WHERE c.strategy_id = ?
            """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "pair config not found: " + id);
        }
        Map<String, Object> out = new LinkedHashMap<>(rows.get(0));
        out.put("common", commonConfig(id));
        out.put("dailyState", dailyState(id));
        out.put("fees", feesForStrategy(id, strategyAccount(id)));
        return out;
    }

    @PutMapping("/strategies/{id}/pair-config")
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody Map<String, Object> body,
                                      Principal principal) {
        String leg1 = text(body, "leg1");
        String leg2 = text(body, "leg2");
        if (leg1.isBlank() || leg2.isBlank() || leg1.equals(leg2)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "leg1/leg2 must be different");
        }
        double ratio = number(body, "priceRatio", 1);
        double tick = number(body, "tickSize", 1);
        if (ratio <= 0 || tick <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "priceRatio/tickSize must be positive");
        }
        // strategy_pair_configs only stores PAIR-private fields.
        // Common execution/risk fields belong to strategy_common_configs.
        jdbc.update("""
            INSERT INTO strategy_pair_configs
                (strategy_id, leg1, leg2, price_ratio, tick_size, alpha, avg_spread_away,
                 entry_spread, exit_spread, remove_spread, max_pair_position,
                 hedge_timeout_millis, cooldown_millis, advanced_json, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, now())
            ON CONFLICT (strategy_id) DO UPDATE SET
                leg1 = EXCLUDED.leg1, leg2 = EXCLUDED.leg2,
                price_ratio = EXCLUDED.price_ratio, tick_size = EXCLUDED.tick_size,
                alpha = EXCLUDED.alpha, avg_spread_away = EXCLUDED.avg_spread_away,
                entry_spread = EXCLUDED.entry_spread, exit_spread = EXCLUDED.exit_spread,
                remove_spread = EXCLUDED.remove_spread,
                max_pair_position = EXCLUDED.max_pair_position,
                hedge_timeout_millis = EXCLUDED.hedge_timeout_millis,
                cooldown_millis = EXCLUDED.cooldown_millis,
                advanced_json = EXCLUDED.advanced_json,
                updated_at = now()
            """, id, leg1, leg2, ratio, tick,
            number(body, "alpha", 0.0000240672), number(body, "avgSpreadAway", 60),
            number(body, "entrySpread", 0.2), number(body, "exitSpread", 0.1),
            number(body, "removeSpread", 0.1), integer(body, "maxPairPosition", 1),
            integer(body, "hedgeTimeoutMillis", 5000), integer(body, "cooldownMillis", 3000),
            toJson(body.get("advanced")));
        jdbc.update("""
            UPDATE strategies
            SET config_json = jsonb_set(jsonb_set(config_json, '{leg1}', to_jsonb(?::text)),
                                        '{leg2}', to_jsonb(?::text))
            WHERE id = ?
            """, leg1, leg2, id);
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, 'PAIR_CONFIG_UPDATE', ?, ?::jsonb)
            """, principal == null ? "system" : principal.getName(), id,
            "{\"leg1\":\"" + escape(leg1) + "\",\"leg2\":\"" + escape(leg2) + "\"}");
        return get(id);
    }

    @GetMapping("/strategies/{id}/daily-state")
    public Map<String, Object> dailyState(@PathVariable String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT strategy_id, to_char(trade_date, 'YYYY-MM-DD') AS trade_date,
                   avg_px, ytd1, today1, ytd2, px1, px2, max_pnl, pnl, updated_at
            FROM strategy_daily_state WHERE strategy_id = ?
            """, id);
        return rows.isEmpty() ? Map.of("strategyId", id) : rows.get(0);
    }

    @PutMapping("/strategies/{id}/daily-state")
    public Map<String, Object> updateDailyState(@PathVariable String id,
                                                @RequestBody Map<String, Object> body) {
        String tradeDate = text(body, "tradeDate");
        if (tradeDate.isBlank()) tradeDate = LocalDate.now().toString();
        jdbc.update("""
            INSERT INTO strategy_daily_state
                (strategy_id, trade_date, avg_px, ytd1, today1, ytd2, px1, px2, max_pnl, pnl, updated_at)
            VALUES (?, ?::date, ?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (strategy_id) DO UPDATE SET
                trade_date = EXCLUDED.trade_date, avg_px = EXCLUDED.avg_px,
                ytd1 = EXCLUDED.ytd1, today1 = EXCLUDED.today1, ytd2 = EXCLUDED.ytd2,
                px1 = EXCLUDED.px1, px2 = EXCLUDED.px2,
                max_pnl = EXCLUDED.max_pnl, pnl = EXCLUDED.pnl, updated_at = now()
            """, id, tradeDate, number(body, "avgPx", 0), integer(body, "ytd1", 0),
            integer(body, "today1", 0), integer(body, "ytd2", 0),
            number(body, "px1", 0), number(body, "px2", 0),
            number(body, "maxPnl", 0), number(body, "pnl", 0));
        return dailyState(id);
    }

    @PostMapping("/strategies/{id}/daily-state/snapshot")
    public Map<String, Object> snapshotDailyState(@PathVariable String id) {
        return dailyStateService.snapshot(id);
    }

    @GetMapping("/instrument-fees")
    public List<Map<String, Object>> fees() {
        return jdbc.queryForList("""
            SELECT account_id, instrument_id, exchange, fee_money_buy, fee_money_sell,
                   fee_volume_buy, fee_volume_sell, multiplier, prev_settle, updated_at
            FROM instrument_fees ORDER BY account_id, instrument_id
            """);
    }

    @PostMapping("/instrument-fees/import")
    public Map<String, Object> importFees(@RequestBody List<Map<String, Object>> rows) {
        int count = 0;
        for (Map<String, Object> row : rows) {
            String instrument = text(row, "instrument");
            if (instrument.isBlank()) instrument = text(row, "instrumentId");
            if (instrument.isBlank()) instrument = text(row, "instrument_id");
            String account = text(row, "account");
            if (account.isBlank()) account = text(row, "accountId");
            if (account.isBlank()) account = text(row, "account_id");
            if (instrument.isBlank() || account.isBlank()) continue;
            Integer exists = jdbc.queryForObject(
                "SELECT count(*) FROM instruments WHERE id = ?", Integer.class, instrument);
            Integer accountExists = jdbc.queryForObject(
                "SELECT count(*) FROM accounts WHERE id = ?", Integer.class, account);
            if (exists == null || exists == 0 || accountExists == null || accountExists == 0) continue;
            jdbc.update("""
                INSERT INTO instrument_fees
                    (account_id, instrument_id, exchange, fee_money_buy, fee_money_sell,
                     fee_volume_buy, fee_volume_sell, multiplier, prev_settle, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                    exchange = EXCLUDED.exchange,
                    fee_money_buy = EXCLUDED.fee_money_buy,
                    fee_money_sell = EXCLUDED.fee_money_sell,
                    fee_volume_buy = EXCLUDED.fee_volume_buy,
                    fee_volume_sell = EXCLUDED.fee_volume_sell,
                    multiplier = EXCLUDED.multiplier, prev_settle = EXCLUDED.prev_settle,
                    updated_at = now()
                """, account, instrument, text(row, "exchange"), number(row, "fee_money_buy", 0),
                number(row, "fee_money_sell", 0), number(row, "fee_volume_buy", 0),
                number(row, "fee_volume_sell", 0), number(row, "multiplier", 1),
                number(row, "prev_settle", 0));
            count++;
        }
        return Map.of("imported", count);
    }

    @PutMapping("/instrument-fees/{accountId}/{instrumentId}")
    public Map<String, Object> updateFee(@PathVariable String accountId,
                                         @PathVariable String instrumentId,
                                         @RequestBody Map<String, Object> body) {
        jdbc.update("""
            INSERT INTO instrument_fees
                (account_id, instrument_id, exchange, fee_money_buy, fee_money_sell,
                 fee_volume_buy, fee_volume_sell, multiplier, prev_settle, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                exchange = EXCLUDED.exchange,
                fee_money_buy = EXCLUDED.fee_money_buy,
                fee_money_sell = EXCLUDED.fee_money_sell,
                fee_volume_buy = EXCLUDED.fee_volume_buy,
                fee_volume_sell = EXCLUDED.fee_volume_sell,
                multiplier = EXCLUDED.multiplier, prev_settle = EXCLUDED.prev_settle,
                updated_at = now()
            """, accountId, instrumentId, text(body, "exchange"), number(body, "feeMoneyBuy", 0),
            number(body, "feeMoneySell", 0), number(body, "feeVolumeBuy", 0),
            number(body, "feeVolumeSell", 0), number(body, "multiplier", 1),
            number(body, "prevSettle", 0));
        return Map.of("instrumentId", instrumentId, "updated", true);
    }

    @GetMapping("/strategy-runtime/pair")
    public Map<String, Object> runtime(@RequestParam String strategyId,
                                       @RequestParam String orsId) {
        Map<String, Object> config = get(strategyId);
        List<Map<String, Object>> ors = jdbc.queryForList("""
            SELECT ors_id, account_id FROM ors_instances WHERE ors_id = ?
            """, orsId);
        Map<String, Object> out = new LinkedHashMap<>();
        Object common = config.get("common");
        if (common instanceof Map<?, ?> commonMap) {
            commonMap.forEach((key, value) -> out.put(String.valueOf(key), value));
            // Runner consumes the common size under its legacy name.
            out.put("order_qty", commonMap.get("size"));
        }
        out.putAll(config);
        out.remove("common");
        out.put("strategyId", strategyId);
        out.put("orsId", orsId);
        out.put("accountId", ors.isEmpty() ? "" : ors.get(0).get("account_id"));
        return out;
    }

    private Map<String, Object> commonConfig(String strategyId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT strategy_id, size, max_size, bid_size, ask_size, bid_max_size,
                   ask_max_size, max_quote_level, supporting_orders, max_orders,
                   max_traded_qty, cross_value, slop_ticks, max_open_orders,
                   max_loss, upnl_loss, stop_loss,
                   to_char(closeout_time, 'HH24:MI') AS closeout_time,
                   to_char(aggressive_flat_time, 'HH24:MI') AS aggressive_flat_time,
                   advanced_json::text AS advanced_json, updated_at
            FROM strategy_common_configs WHERE strategy_id = ?
            """, strategyId);
        return rows.isEmpty() ? CommonConfigDefaults.of(strategyId) : rows.get(0);
    }

    private List<Map<String, Object>> feesForStrategy(String strategyId, String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return List.of();
        }
        return jdbc.queryForList("""
            SELECT f.account_id, f.instrument_id, f.exchange, f.fee_money_buy, f.fee_money_sell,
                   f.fee_volume_buy, f.fee_volume_sell, f.multiplier, f.prev_settle
            FROM instrument_fees f
            JOIN strategy_pair_configs c
              ON f.instrument_id IN (c.leg1, c.leg2)
            WHERE c.strategy_id = ? AND f.account_id = ?
            ORDER BY f.instrument_id
            """, strategyId, accountId);
    }

    private String strategyAccount(String strategyId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT account_id FROM strategy_deployments
            WHERE strategy_id = ? ORDER BY deployment_id DESC LIMIT 1
            """, strategyId);
        return rows.isEmpty() ? "" : String.valueOf(rows.get(0).get("account_id"));
    }

    private static String toJson(Object value) {
        if (!(value instanceof Map<?, ?> map) || map.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(String.valueOf(entry.getKey()).replace("\"", "\\\"")).append("\":");
            Object item = entry.getValue();
            if (item == null) {
                sb.append("null");
            } else if (item instanceof Number || item instanceof Boolean) {
                sb.append(item);
            } else {
                sb.append('"').append(String.valueOf(item).replace("\\", "\\\\")
                    .replace("\"", "\\\"")).append('"');
            }
        }
        return sb.append('}').toString();
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static double number(Map<String, Object> body, String key, double fallback) {
        Object value = body.get(key);
        return value instanceof Number n ? n.doubleValue()
            : value == null || String.valueOf(value).isBlank() ? fallback
            : Double.parseDouble(String.valueOf(value));
    }

    private static int integer(Map<String, Object> body, String key, int fallback) {
        Object value = body.get(key);
        return value instanceof Number n ? n.intValue()
            : value == null || String.valueOf(value).isBlank() ? fallback
            : Integer.parseInt(String.valueOf(value));
    }

    private static String time(Map<String, Object> body, String key) {
        String value = text(body, key);
        return value.isBlank() ? null : value;
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
