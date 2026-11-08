package com.quantlink.fin.control.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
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
    private final LedgerService ledger;
    private final ObjectMapper json = new ObjectMapper();

    public SettlementService(AeronOrderMapper orders, InstrumentMarginMapper margins,
                             LedgerService ledger) {
        this.orders = orders;
        this.margins = margins;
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
            int todayLong = intValue(position.get("today_long"));
            int todayShort = intValue(position.get("today_short"));
            int yesterdayLong = intValue(position.get("yesterday_long"));
            int yesterdayShort = intValue(position.get("yesterday_short"));
            double avg = number(position.get("avg_price"));
            int net = longQty - shortQty;
            if (net == 0 && longQty == 0 && shortQty == 0) continue;

            Double price = prices.get(instrument);
            if (price == null || price <= 0) {
                throw new IllegalArgumentException("settlement price missing for " + instrument);
            }
            double multiplier = orders.findMultiplier(instrument) == null
                ? 1 : orders.findMultiplier(instrument);
            double pnl = net >= 0
                ? (price - avg) * net * multiplier
                : (avg - price) * (-net) * multiplier;
            totalPnl += pnl;
            margin += marginFor(accountId, instrument, net, price, multiplier);

            // CTP tomorrow: today's positions become yesterday's; average price
            // is reset to the settlement price and the PnL is cash-settled.
            long nextLong = (long) longQty;
            long nextShort = (long) shortQty;
            orders.upsertPosition(accountId, instrument, (int) nextLong, (int) nextShort,
                0, 0, (int) nextLong, (int) nextShort, price);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("instrument_id", instrument);
            row.put("net_qty", net);
            row.put("settlement_price", price);
            row.put("pnl", pnl);
            settled.add(row);
            ledger.recordRealizedPnl(accountId,
                "SETTLE-" + accountId + "-" + tradingDay + "-" + instrument, pnl);
        }
        orders.updateAccountMargin(accountId, margin);
        orders.insertSettlement(accountId, tradingDay, totalPnl, margin,
            json.valueToTree(settled).toString());
        return new Result(accountId, tradingDay, totalPnl, margin, settled.size());
    }

    private double marginFor(String accountId, String instrument, int net,
                             double price, double multiplier) {
        Map<String, Object> rate = margins.find(accountId, instrument, "SPECULATION");
        if (rate == null) {
            throw new IllegalArgumentException("margin rate missing for " + instrument);
        }
        double byMoney = number(net > 0
            ? rate.get("long_margin_ratio_by_money")
            : rate.get("short_margin_ratio_by_money"));
        double byVolume = number(net > 0
            ? rate.get("long_margin_ratio_by_volume")
            : rate.get("short_margin_ratio_by_volume"));
        return Math.abs(net) * (multiplier * price * byMoney + byVolume);
    }

    private static int intValue(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
    }
}
