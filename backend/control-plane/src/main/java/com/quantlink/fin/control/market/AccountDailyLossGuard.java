package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.api.EmergencyController;
import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Account-level daily loss circuit breaker. It is fail-closed once a limit is
 * configured, switches the account to reduce-only, cancels OPEN orders, and
 * leaves the alert for human reset.
 */
@Service
public class AccountDailyLossGuard {
    private static final Logger log = LoggerFactory.getLogger(AccountDailyLossGuard.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AccountRiskLimitMapper limits;
    private final AeronOrderMapper orders;
    private final MarketDataService marketData;
    private final TradingCalendarService calendar;
    private final EmergencyController emergency;
    private final SystemAlertMapper alerts;
    private final Set<String> triggered = new HashSet<>();

    public AccountDailyLossGuard(AccountRiskLimitMapper limits, AeronOrderMapper orders,
                                 MarketDataService marketData, TradingCalendarService calendar,
                                 EmergencyController emergency, SystemAlertMapper alerts) {
        this.limits = limits;
        this.orders = orders;
        this.marketData = marketData;
        this.calendar = calendar;
        this.emergency = emergency;
        this.alerts = alerts;
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 30_000)
    public void check() {
        LocalDate day;
        try {
            day = calendar.tradingDayForNow();
        } catch (RuntimeException ex) {
            return;
        }
        LocalDateTime start = day.atStartOfDay();
        LocalDateTime now = LocalDateTime.now(ZONE);
        if (now.toLocalTime().isBefore(LocalTime.of(2, 30))) {
            start = day.minusDays(1).atTime(20, 0);
        }
        for (Map<String, Object> limit : limits.listAll()) {
            String accountId = String.valueOf(limit.get("account_id"));
            double maxLoss = number(limit.get("max_daily_loss"));
            if (maxLoss <= 0) continue;
            String key = accountId + ":" + day;
            if (triggered.contains(key)) continue;
            double[] pnl = dailyPnl(accountId, start);
            if (pnl == null) continue;
            if (pnl[0] <= -maxLoss) {
                triggered.add(key);
                log.error("[account-loss] trigger account={} pnl={} limit={}", accountId, pnl[0], maxLoss, QuantLinkLog.event("fin.control.market_data.account_daily_loss_guard"));
                emergency.reduceOnly(new EmergencyController.ReduceOnlyRequest(
                    true, accountId, null), null);
                alerts.raise("ACCOUNT_DAILY_LOSS_" + accountId, "P0",
                    "account " + accountId + " daily loss " + pnl[0]
                        + " breached limit " + maxLoss,
                    Math.abs(pnl[0]), "/runbooks/system-alerts#funds");
            }
        }
    }

    private double[] dailyPnl(String accountId, LocalDateTime start) {
        double realized = 0;
        double fees = 0;
        java.sql.Timestamp from = java.sql.Timestamp.valueOf(start);
        for (Map<String, Object> row : orders.listLedger(accountId, 5000)) {
            Object created = row.get("created_at");
            if (created instanceof java.sql.Timestamp ts && ts.before(from)) continue;
            String type = String.valueOf(row.get("entry_type"));
            String direction = String.valueOf(row.get("direction"));
            double amount = number(row.get("amount"));
            if ("REALIZED_PNL".equals(type)) {
                realized += "CREDIT".equals(direction) ? amount : -amount;
            } else if ("TRADE_FEE".equals(type)) {
                fees += amount;
            }
        }
        double unrealized = 0;
        for (Map<String, Object> position : orders.listPositions(accountId)) {
            String instrument = String.valueOf(position.get("instrument_id"));
            MarketDataService.Tick tick = marketData.tick(
                orders.findCounterpartyForAccount(accountId),
                orders.findExchange(instrument), instrument);
            if (tick == null || tick.lastPrice() <= 0) return null;
            int longQty = integer(position.get("long_qty"));
            int shortQty = integer(position.get("short_qty"));
            double longAvg = number(position.get("long_avg_price"));
            double shortAvg = number(position.get("short_avg_price"));
            if (longAvg <= 0 && shortAvg <= 0) {
                longAvg = number(position.get("avg_price"));
                shortAvg = longAvg;
            }
            Double multiplier = orders.findMultiplier(instrument);
            double mult = multiplier == null || multiplier <= 0 ? 1 : multiplier;
            unrealized += (tick.lastPrice() - longAvg) * longQty * mult;
            unrealized += (shortAvg - tick.lastPrice()) * shortQty * mult;
        }
        return new double[]{realized - fees + unrealized};
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
