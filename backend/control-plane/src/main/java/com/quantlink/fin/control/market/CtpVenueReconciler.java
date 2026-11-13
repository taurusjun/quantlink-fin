package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.CloseSnapshotMapper;
import com.quantlink.fin.control.mapper.CtpSnapshotMapper;
import com.quantlink.fin.control.mapper.TradingMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Compares authoritative CTP account equity with the local ledger. CTP
 * position snapshots replace the local position book through
 * PositionSnapshotConsumer; this check keeps the cash/margin side from
 * silently drifting.
 */
@Service
public class CtpVenueReconciler {
    private final AccountSnapshotService snapshots;
    private final CtpSnapshotMapper ctpSnapshots;
    private final TradingMapper trading;
    private final CloseSnapshotMapper closeSnapshots;
    private final TradingCalendarService calendar;
    private final boolean enabled;
    private final long maxAgeSeconds;
    private final double absoluteTolerance;
    private final double relativeTolerance;

    public CtpVenueReconciler(
        AccountSnapshotService snapshots,
        CtpSnapshotMapper ctpSnapshots,
        TradingMapper trading,
        CloseSnapshotMapper closeSnapshots,
        TradingCalendarService calendar,
        @Value("${qf.recon.ctp.enabled:true}") boolean enabled,
        @Value("${qf.recon.ctp.max-age-seconds:90}") long maxAgeSeconds,
        @Value("${qf.recon.ctp.absolute-tolerance:1.0}") double absoluteTolerance,
        @Value("${qf.recon.ctp.relative-tolerance:0.0001}") double relativeTolerance) {
        this.snapshots = snapshots;
        this.ctpSnapshots = ctpSnapshots;
        this.trading = trading;
        this.closeSnapshots = closeSnapshots;
        this.calendar = calendar;
        this.enabled = enabled;
        this.maxAgeSeconds = maxAgeSeconds;
        this.absoluteTolerance = absoluteTolerance;
        this.relativeTolerance = relativeTolerance;
    }

    public VenueReconciler.Result check(String accountId) {
        if (!enabled) {
            return new VenueReconciler.Result(true, "LOCAL_ONLY", false, 0, 0, List.of());
        }
        if (accountId == null || accountId.isBlank()) {
            return new VenueReconciler.Result(false, "CTP_VENUE", false, 0, 0,
                List.of("account is required for CTP reconciliation"));
        }
        Map<String, Object> snapshot = snapshots.latest(accountId);
        if (snapshot == null) {
            return new VenueReconciler.Result(false, "CTP_VENUE", false, 0, 0,
                List.of("CTP account snapshot missing: " + accountId));
        }
        double age = number(snapshot.get("age_seconds"));
        if (age > maxAgeSeconds) {
            return new VenueReconciler.Result(false, "CTP_VENUE", true, 0, 0,
                List.of("CTP account snapshot stale: ageSeconds=" + age));
        }
        List<Map<String, Object>> accounts = trading.findAccount(accountId);
        if (accounts == null || accounts.isEmpty()) {
            return new VenueReconciler.Result(false, "CTP_VENUE", true, 0, 0,
                List.of("local account missing: " + accountId));
        }
        Map<String, Object> local = accounts.get(0);
        List<String> differences = new ArrayList<>();
        compare("balance", local.get("balance"), snapshot.get("balance"), differences);
        compare("available", local.get("available"), snapshot.get("available"), differences);
        compare("margin", local.get("margin"), snapshot.get("margin"), differences);

        java.time.Instant ordersAt = ctpSnapshots.latestState(accountId, "ORDERS");
        java.time.Instant tradesAt = ctpSnapshots.latestState(accountId, "TRADES");
        if (ordersAt == null || ordersAt.isBefore(java.time.Instant.now()
            .minusSeconds(maxAgeSeconds))) {
            differences.add("CTP order snapshot missing or stale: " + ordersAt);
        } else {
            compareOrders(accountId, differences);
        }
        if (tradesAt == null || tradesAt.isBefore(java.time.Instant.now()
            .minusSeconds(maxAgeSeconds))) {
            differences.add("CTP trade snapshot missing or stale: " + tradesAt);
        } else {
            compareTrades(accountId, differences);
        }
        return new VenueReconciler.Result(differences.isEmpty(), "CTP_VENUE", true,
            0, 0, differences);
    }

    private void compareOrders(String accountId, List<String> differences) {
        Map<Long, Map<String, Object>> local = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : ctpSnapshots.listLocalOpenOrders(accountId)) {
            local.put(((Number) row.get("client_order_id")).longValue(), row);
        }
        Map<Long, Map<String, Object>> venue = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : ctpSnapshots.listCtpOpenOrders(accountId)) {
            venue.put(((Number) row.get("client_order_id")).longValue(), row);
        }
        for (Long id : local.keySet()) {
            if (!venue.containsKey(id)) differences.add("CTP missing order=" + id);
        }
        for (Long id : venue.keySet()) {
            if (!local.containsKey(id)) differences.add("local missing CTP order=" + id);
        }
        for (Map.Entry<Long, Map<String, Object>> entry : local.entrySet()) {
            Map<String, Object> remote = venue.get(entry.getKey());
            if (remote == null) continue;
            int localFilled = ((Number) entry.getValue().get("filled_qty")).intValue();
            int remoteFilled = ((Number) remote.get("filled_qty")).intValue();
            if (localFilled != remoteFilled) {
                differences.add("CTP filled order=" + entry.getKey()
                    + " local=" + localFilled + " ctp=" + remoteFilled);
            }
        }
    }

    private void compareTrades(String accountId, List<String> differences) {
        String ctpDay = ctpSnapshots.latestTradingDay(accountId);
        if (ctpDay == null || ctpDay.isBlank()) {
            try {
                ctpDay = calendar.tradingDayForNow()
                    .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
            } catch (RuntimeException ex) {
                differences.add("trading calendar unavailable for CTP trade reconciliation");
                return;
            }
        }
        java.time.Instant baselineAt = closeSnapshots.maxBaselineAsOf("ACCOUNT", accountId);
        List<Map<String, Object>> venue =
            ctpSnapshots.listCtpTrades(accountId, ctpDay, null);
        List<Map<String, Object>> local =
            ctpSnapshots.listLocalTrades(accountId, ctpDay, null);
        List<String> baseline = new java.util.ArrayList<>(
            ctpSnapshots.listTradeBaseline(accountId, ctpDay));
        if (baseline.isEmpty() && !venue.isEmpty()) {
            for (Map<String, Object> row : venue) {
                String tradeId = String.valueOf(row.get("trade_id")).trim();
                ctpSnapshots.insertTradeBaseline(accountId, ctpDay, tradeId);
                baseline.add(tradeId);
            }
        }
        java.util.Set<String> baselineSet = new java.util.HashSet<>(baseline);
        if (!baselineSet.isEmpty()) {
            List<Map<String, Object>> filteredVenue = new java.util.ArrayList<>();
            for (Map<String, Object> row : venue) {
                if (!baselineSet.contains(String.valueOf(row.get("trade_id")).trim())) {
                    filteredVenue.add(row);
                }
            }
            venue = filteredVenue;
            List<Map<String, Object>> filteredLocal = new java.util.ArrayList<>();
            for (Map<String, Object> row : local) {
                if (!baselineSet.contains(String.valueOf(row.get("trade_id")).trim())) {
                    filteredLocal.add(row);
                }
            }
            local = filteredLocal;
        }
        String localDay = ctpDay;
        // Night-session CTP trades carry the next trading day while the local
        // order/trade row may have been created on the previous calendar day.
        if (local.isEmpty() && !venue.isEmpty()) {
            try {
                localDay = java.time.LocalDate.parse(ctpDay,
                    java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                    .minusDays(1)
                    .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
                local = ctpSnapshots.listLocalTrades(accountId, localDay, baselineAt);
            } catch (RuntimeException ignored) {
                localDay = ctpDay;
            }
        }
        long localQty = local.stream().mapToLong(row -> ((Number) row.get("qty")).longValue()).sum();
        long venueQty = venue.stream().mapToLong(row -> ((Number) row.get("qty")).longValue()).sum();
        if (local.size() != venue.size() || localQty != venueQty) {
            differences.add("CTP trades ctpDay=" + ctpDay + " localDay=" + localDay
                + " localCount=" + local.size() + " ctpCount=" + venue.size()
                + " localQty=" + localQty + " ctpQty=" + venueQty);
        }
    }

    private void compare(String field, Object localValue, Object venueValue,
                         List<String> differences) {
        double local = number(localValue);
        double venue = number(venueValue);
        double tolerance = Math.max(absoluteTolerance,
            relativeTolerance * Math.max(Math.abs(local), Math.abs(venue)));
        if (Math.abs(local - venue) > tolerance) {
            differences.add(field + " local=" + local + " ctp=" + venue
                + " tolerance=" + tolerance);
        }
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
