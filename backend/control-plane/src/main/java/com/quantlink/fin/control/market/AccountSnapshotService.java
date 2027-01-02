package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.AccountSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** Persists authoritative venue account-equity snapshots for reconciliation. */
@Service
public class AccountSnapshotService {
    private static final Logger log = LoggerFactory.getLogger(AccountSnapshotService.class);
    private final AccountSnapshotMapper mapper;
    private final ScopedQuoteService quotes;
    private final TradingCalendarService calendar;
    private final double maxAbsUnrealized;

    public AccountSnapshotService(AccountSnapshotMapper mapper, ScopedQuoteService quotes,
                                  TradingCalendarService calendar,
                                  @Value("${qf.account.pnl.max-abs:100000000}") double maxAbsUnrealized) {
        this.mapper = mapper;
        this.quotes = quotes;
        this.calendar = calendar;
        this.maxAbsUnrealized = Math.max(1_000_000, maxAbsUnrealized);
    }

    public void record(String accountId, double balance, double available, double margin,
                       double commission, double deposit, double withdraw, long snapshotAtNanos) {
        if (accountId == null || accountId.isBlank() || snapshotAtNanos <= 0) return;
        mapper.insert(accountId, balance, available, margin, commission, snapshotAtNanos);
        mapper.updateBalances(accountId, balance, available, margin);
        Map<String, Object> pnl = mapper.pnlComponents(accountId, snapshotAtNanos);
        double realized = pnl == null ? 0 : number(pnl.get("realized"));
        double fees = pnl == null ? 0 : number(pnl.get("fees"));
        double unrealized = unrealized(accountId);
        if (!Double.isFinite(unrealized) || Math.abs(unrealized) > maxAbsUnrealized) {
            log.error("[account-pnl] rejected outlier account={} unrealized={} limit={}",
                accountId, unrealized, maxAbsUnrealized, QuantLinkLog.event("fin.control.market_data.account_snapshot_service"));
            return;
        }
        String tradingDay = calendar.tradingDayForNow().toString();
        Double preCloseEquity = mapper.previousEquity(accountId, tradingDay);
        mapper.insertPnlSnapshot(accountId, tradingDay, balance, available, margin, commission,
            realized, unrealized, fees, deposit, withdraw, preCloseEquity, snapshotAtNanos);
    }

    public Map<String, Object> latest(String accountId) {
        return mapper.latest(accountId);
    }

    private double unrealized(String accountId) {
        List<Map<String, Object>> positions = mapper.listPositions(accountId);
        double total = 0;
        for (Map<String, Object> position : positions) {
            String instrument = String.valueOf(position.get("instrument_id"));
            MarketDataService.Tick tick = quotes.forAccount(accountId, instrument);
            if (tick == null || tick.lastPrice() <= 0) continue;
            String source = tick.source() == null ? "" : tick.source().toLowerCase();
            if (source.contains("fixed") || source.contains("simulated")
                || System.currentTimeMillis() - tick.timestampMs() > 5_000) {
                continue;
            }
            double last = tick.lastPrice();
            double multiplier = number(position.get("multiplier"));
            int longQty = intValue(position.get("long_qty"));
            int shortQty = intValue(position.get("short_qty"));
            double longAvg = number(position.get("long_avg_price"));
            double shortAvg = number(position.get("short_avg_price"));
            total += (last - longAvg) * longQty * multiplier;
            total += (shortAvg - last) * shortQty * multiplier;
        }
        return total;
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
