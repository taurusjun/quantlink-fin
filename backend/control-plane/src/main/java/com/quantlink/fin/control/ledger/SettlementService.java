package com.quantlink.fin.control.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.BookPositionMapper;
import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CTP-style daily settlement. Settlement prices are supplied by the CTP
 * query/refresh job; this service never invents a price. If any open position
 * lacks an authoritative price the whole settlement is rejected.
 */
@Service
public class SettlementService {
    private final AeronOrderMapper orders;
    private final InstrumentMarginMapper margins;
    private final StrategyPositionMapper strategyPositions;
    private final BookPositionMapper bookPositions;
    private final LedgerService ledger;
    private final ObjectMapper json = new ObjectMapper();

    public SettlementService(AeronOrderMapper orders, InstrumentMarginMapper margins,
                             StrategyPositionMapper strategyPositions,
                             BookPositionMapper bookPositions, LedgerService ledger) {
        this.orders = orders;
        this.margins = margins;
        this.strategyPositions = strategyPositions;
        this.bookPositions = bookPositions;
        this.ledger = ledger;
    }

    public record Result(String accountId, int tradingDay, double totalPnl,
                         double margin, int positions) {
    }

    @Transactional
    public Result settle(String accountId, int tradingDay, Map<String, Double> prices) {
        Map<String, Object> existing = orders.findSettlement(accountId, tradingDay);
        if (existing != null) {
            return new Result(accountId, tradingDay, number(existing.get("total_pnl")),
                number(existing.get("margin")), 0);
        }
        List<Map<String, Object>> positions = orders.listPositions(accountId);
        double totalPnl = 0;
        double margin = 0;
        List<Map<String, Object>> settled = new ArrayList<>();
        for (Map<String, Object> position : positions) {
            String instrument = String.valueOf(position.get("instrument_id"));
            int longQty = intValue(position.get("long_qty"));
            int shortQty = intValue(position.get("short_qty"));
            double avg = number(position.get("avg_price"));
            int net = longQty - shortQty;
            if (net == 0 && longQty == 0 && shortQty == 0) continue;

            Double price = prices.get(instrument);
            if (price == null || price <= 0) {
                throw new IllegalArgumentException("settlement price missing for " + instrument);
            }
            Double multiplierValue = orders.findMultiplier(instrument);
            if (multiplierValue == null || multiplierValue <= 0) {
                throw new IllegalArgumentException("instrument multiplier missing: " + instrument);
            }
            double multiplier = multiplierValue;
            double longAvg = number(position.get("long_avg_price"));
            double shortAvg = number(position.get("short_avg_price"));
            if (longAvg <= 0 && shortAvg <= 0) {
                longAvg = avg;
                shortAvg = avg;
            }
            double pnl = (price - longAvg) * longQty * multiplier
                + (shortAvg - price) * shortQty * multiplier;
            totalPnl += pnl;
            margin += marginFor(accountId, instrument, longQty, price, multiplier, true)
                + marginFor(accountId, instrument, shortQty, price, multiplier, false);

            // CTP tomorrow: today's positions become yesterday's; average price
            // is reset to the settlement price and the PnL is cash-settled.
            // Long and short are kept separately because CTP allows both legs.
            orders.upsertPositionLedger(accountId, instrument, longQty, shortQty,
                0, 0, longQty, shortQty, price, price, price);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("instrument_id", instrument);
            row.put("net_qty", net);
            row.put("long_qty", longQty);
            row.put("short_qty", shortQty);
            row.put("settlement_price", price);
            row.put("pnl", pnl);
            settled.add(row);
            ledger.recordRealizedPnl(accountId,
                "SETTLE-" + accountId + "-" + tradingDay + "-" + instrument, pnl);
        }
        orders.updateAccountMargin(accountId, margin);
        // Strategy/book ledgers follow the same CTP today->yesterday boundary.
        // Their average entry price is retained for attribution PnL; only the
        // day bucket changes so close-today/close-yesterday stays truthful.
        strategyPositions.rollover(accountId);
        bookPositions.rollover(accountId);
        orders.insertSettlement(accountId, tradingDay, totalPnl, margin,
            json.valueToTree(settled).toString());
        return new Result(accountId, tradingDay, totalPnl, margin, settled.size());
    }

    private double marginFor(String accountId, String instrument, int qty,
                             double price, double multiplier, boolean longSide) {
        if (qty <= 0) return 0;
        Map<String, Object> rate = margins.find(accountId, instrument, "SPECULATION");
        if (rate == null) {
            throw new IllegalArgumentException("margin rate missing for " + instrument);
        }
        double byMoney = number(rate.get(longSide
            ? "long_margin_ratio_by_money" : "short_margin_ratio_by_money"));
        double byVolume = number(rate.get(longSide
            ? "long_margin_ratio_by_volume" : "short_margin_ratio_by_volume"));
        return qty * (multiplier * price * byMoney + byVolume);
    }

    private static int intValue(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
    }
}
