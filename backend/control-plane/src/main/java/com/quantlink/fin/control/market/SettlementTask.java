package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.ledger.SettlementService;
import com.quantlink.fin.control.mapper.SettlementPriceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Post-close CTP settlement. It only runs when the CTP adapter has published
 * authoritative SettlementPrice values for the current trading day.
 */
@Service
public class SettlementTask {
    private static final Logger log = LoggerFactory.getLogger(SettlementTask.class);

    private final JdbcTemplate jdbc;
    private final SettlementPriceMapper prices;
    private final SettlementService settlements;
    private final TradingCalendarService calendar;

    public SettlementTask(JdbcTemplate jdbc, SettlementPriceMapper prices,
                          SettlementService settlements, TradingCalendarService calendar) {
        this.jdbc = jdbc;
        this.prices = prices;
        this.settlements = settlements;
        this.calendar = calendar;
    }

    public void run() {
        String day = calendar.tradingDayForNow().toString();
        List<String> accounts = jdbc.queryForList("""
            SELECT DISTINCT p.account_id
            FROM positions p
            JOIN accounts a ON a.id = p.account_id
            JOIN venue_configs v ON v.id = a.venue_id
            WHERE v.venue_type = 'CTP'
              AND (p.long_qty > 0 OR p.short_qty > 0)
            ORDER BY p.account_id
            """, String.class);
        if (accounts.isEmpty()) {
            log.info("[settlement] no CTP positions for {}", day, QuantLinkLog.event("fin.control.market_data.settlement_task"));
            return;
        }
        Map<String, Double> dayPrices = new LinkedHashMap<>();
        for (Map<String, Object> row : prices.findDay(day)) {
            Object value = row.get("price");
            if (value instanceof Number number && number.doubleValue() > 0) {
                dayPrices.put(String.valueOf(row.get("instrument_id")), number.doubleValue());
            }
        }
        if (dayPrices.isEmpty()) {
            throw new IllegalStateException(
                "no authoritative CTP settlement prices for " + day
                    + "; refusing to settle");
        }
        int tradingDay = Integer.parseInt(day.replace("-", ""));
        for (String account : accounts) {
            try {
                SettlementService.Result result = settlements.settle(account, tradingDay, dayPrices);
                log.info("[settlement] account={} day={} positions={} pnl={} margin={}",
                    account, day, result.positions(), result.totalPnl(), result.margin(), QuantLinkLog.event("fin.control.market_data.settlement_task"));
            } catch (RuntimeException ex) {
                throw new IllegalStateException(
                    "settlement failed for " + account + ": " + ex.getMessage(), ex);
            }
        }
    }
}
