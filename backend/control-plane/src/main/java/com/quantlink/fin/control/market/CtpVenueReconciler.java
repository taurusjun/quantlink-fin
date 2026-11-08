package com.quantlink.fin.control.market;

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
    private final TradingMapper trading;
    private final boolean enabled;
    private final long maxAgeSeconds;
    private final double absoluteTolerance;
    private final double relativeTolerance;

    public CtpVenueReconciler(
        AccountSnapshotService snapshots,
        TradingMapper trading,
        @Value("${qf.recon.ctp.enabled:true}") boolean enabled,
        @Value("${qf.recon.ctp.max-age-seconds:90}") long maxAgeSeconds,
        @Value("${qf.recon.ctp.absolute-tolerance:1.0}") double absoluteTolerance,
        @Value("${qf.recon.ctp.relative-tolerance:0.0001}") double relativeTolerance) {
        this.snapshots = snapshots;
        this.trading = trading;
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
        return new VenueReconciler.Result(differences.isEmpty(), "CTP_VENUE", true,
            0, 0, differences);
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
