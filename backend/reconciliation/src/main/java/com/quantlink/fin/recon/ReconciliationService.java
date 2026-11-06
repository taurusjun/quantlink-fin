package com.quantlink.fin.recon;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Compares ORS Core state with the venue/CTP state. Used for shadow runs and
 * the pre-switch reconciliation gate.
 */
public final class ReconciliationService {
    public record OrderRecord(
        long clientOrderId,
        String instrumentId,
        String side,
        int qty,
        int filledQty,
        String status,
        double price
    ) {
    }

    public record TradeRecord(
        String tradeId,
        long clientOrderId,
        String instrumentId,
        String side,
        double price,
        int qty,
        double fee
    ) {
    }

    public record AccountRecord(
        String accountId,
        double balance,
        double available,
        double margin,
        double commission
    ) {
    }

    public record PositionRecord(
        String instrumentId,
        int longQty,
        int shortQty,
        double avgPrice
    ) {
    }

    public enum DifferenceType {
        MISSING_OURS,
        MISSING_VENUE,
        FIELD_MISMATCH
    }

    public record Difference(
        DifferenceType type,
        String key,
        String field,
        String ours,
        String venue
    ) {
    }

    public record Report(
        String scope,
        int ours,
        int venue,
        List<Difference> differences
    ) {
        public Report {
            differences = List.copyOf(differences);
        }

        public boolean passed() {
            return differences.isEmpty();
        }
    }

    public Report compareOrders(List<OrderRecord> ours, List<OrderRecord> venue) {
        Map<Long, OrderRecord> left = indexOrders(ours);
        Map<Long, OrderRecord> right = indexOrders(venue);
        List<Difference> diffs = new ArrayList<>();

        for (Long id : left.keySet()) {
            if (!right.containsKey(id)) {
                diffs.add(new Difference(DifferenceType.MISSING_VENUE, Long.toString(id), "", "", ""));
                continue;
            }
            OrderRecord a = left.get(id);
            OrderRecord b = right.get(id);
            compare(diffs, Long.toString(id), "instrument", a.instrumentId(), b.instrumentId());
            compare(diffs, Long.toString(id), "side", a.side(), b.side());
            compare(diffs, Long.toString(id), "qty", a.qty(), b.qty());
            compare(diffs, Long.toString(id), "filledQty", a.filledQty(), b.filledQty());
            compare(diffs, Long.toString(id), "status", a.status(), b.status());
            comparePrice(diffs, Long.toString(id), "price", a.price(), b.price());
        }
        for (Long id : right.keySet()) {
            if (!left.containsKey(id)) {
                diffs.add(new Difference(DifferenceType.MISSING_OURS, Long.toString(id), "", "", ""));
            }
        }
        return new Report("orders", ours.size(), venue.size(), diffs);
    }

    public Report comparePositions(List<PositionRecord> ours, List<PositionRecord> venue) {
        Map<String, PositionRecord> left = indexPositions(ours);
        Map<String, PositionRecord> right = indexPositions(venue);
        List<Difference> diffs = new ArrayList<>();
        Set<String> keys = new HashSet<>(left.keySet());
        keys.addAll(right.keySet());

        for (String key : keys) {
            PositionRecord a = left.get(key);
            PositionRecord b = right.get(key);
            if (a == null) {
                diffs.add(new Difference(DifferenceType.MISSING_OURS, key, "", "", ""));
                continue;
            }
            if (b == null) {
                diffs.add(new Difference(DifferenceType.MISSING_VENUE, key, "", "", ""));
                continue;
            }
            compare(diffs, key, "longQty", a.longQty(), b.longQty());
            compare(diffs, key, "shortQty", a.shortQty(), b.shortQty());
            comparePrice(diffs, key, "avgPrice", a.avgPrice(), b.avgPrice());
        }
        return new Report("positions", ours.size(), venue.size(), diffs);
    }

    public Report compareTrades(List<TradeRecord> ours, List<TradeRecord> venue) {
        Map<String, TradeRecord> left = indexTrades(ours);
        Map<String, TradeRecord> right = indexTrades(venue);
        List<Difference> diffs = new ArrayList<>();
        Set<String> keys = new HashSet<>(left.keySet());
        keys.addAll(right.keySet());
        for (String key : keys) {
            TradeRecord a = left.get(key);
            TradeRecord b = right.get(key);
            if (a == null) {
                diffs.add(new Difference(DifferenceType.MISSING_OURS, key, "", "", ""));
                continue;
            }
            if (b == null) {
                diffs.add(new Difference(DifferenceType.MISSING_VENUE, key, "", "", ""));
                continue;
            }
            compare(diffs, key, "clientOrderId", a.clientOrderId(), b.clientOrderId());
            compare(diffs, key, "instrument", a.instrumentId(), b.instrumentId());
            compare(diffs, key, "side", a.side(), b.side());
            compare(diffs, key, "qty", a.qty(), b.qty());
            comparePrice(diffs, key, "price", a.price(), b.price());
            comparePrice(diffs, key, "fee", a.fee(), b.fee());
        }
        return new Report("trades", ours.size(), venue.size(), diffs);
    }

    public Report compareAccounts(List<AccountRecord> ours, List<AccountRecord> venue) {
        Map<String, AccountRecord> left = indexAccounts(ours);
        Map<String, AccountRecord> right = indexAccounts(venue);
        List<Difference> diffs = new ArrayList<>();
        Set<String> keys = new HashSet<>(left.keySet());
        keys.addAll(right.keySet());
        for (String key : keys) {
            AccountRecord a = left.get(key);
            AccountRecord b = right.get(key);
            if (a == null) {
                diffs.add(new Difference(DifferenceType.MISSING_OURS, key, "", "", ""));
                continue;
            }
            if (b == null) {
                diffs.add(new Difference(DifferenceType.MISSING_VENUE, key, "", "", ""));
                continue;
            }
            comparePrice(diffs, key, "balance", a.balance(), b.balance());
            comparePrice(diffs, key, "available", a.available(), b.available());
            comparePrice(diffs, key, "margin", a.margin(), b.margin());
            comparePrice(diffs, key, "commission", a.commission(), b.commission());
        }
        return new Report("accounts", ours.size(), venue.size(), diffs);
    }

    private static Map<Long, OrderRecord> indexOrders(List<OrderRecord> orders) {
        Map<Long, OrderRecord> out = new HashMap<>();
        for (OrderRecord order : orders) {
            out.put(order.clientOrderId(), order);
        }
        return out;
    }

    private static Map<String, TradeRecord> indexTrades(List<TradeRecord> trades) {
        Map<String, TradeRecord> out = new HashMap<>();
        for (TradeRecord trade : trades) {
            out.put(trade.tradeId(), trade);
        }
        return out;
    }

    private static Map<String, AccountRecord> indexAccounts(List<AccountRecord> accounts) {
        Map<String, AccountRecord> out = new HashMap<>();
        for (AccountRecord account : accounts) {
            out.put(account.accountId(), account);
        }
        return out;
    }

    private static Map<String, PositionRecord> indexPositions(List<PositionRecord> positions) {
        Map<String, PositionRecord> out = new HashMap<>();
        for (PositionRecord position : positions) {
            out.put(position.instrumentId(), position);
        }
        return out;
    }

    private static void compare(List<Difference> diffs, String key, String field, Object a, Object b) {
        if (!Objects.equals(a, b)) {
            diffs.add(new Difference(DifferenceType.FIELD_MISMATCH, key, field,
                String.valueOf(a), String.valueOf(b)));
        }
    }

    private static void comparePrice(List<Difference> diffs, String key, String field, double a, double b) {
        if (Math.abs(a - b) > 1e-6) {
            diffs.add(new Difference(DifferenceType.FIELD_MISMATCH, key, field,
                Double.toString(a), Double.toString(b)));
        }
    }
}
