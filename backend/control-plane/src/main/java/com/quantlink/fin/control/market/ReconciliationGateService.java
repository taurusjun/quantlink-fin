package com.quantlink.fin.control.market;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * One pre-trade reconciliation gate for every OPEN entry point: manual HTTP,
 * strategy HTTP, and the Aeron runner. CLOSE/CANCEL callers must not invoke it.
 */
@Service
public class ReconciliationGateService {
    public record Result(boolean passed, String reason) {
    }

    private final ScopedReconciliationService scoped;
    private final VenueReconciliationRouter venues;
    private final boolean enabled;

    public ReconciliationGateService(
        ScopedReconciliationService scoped,
        VenueReconciliationRouter venues,
        @Value("${qf.recon.gate.enabled:true}") boolean enabled) {
        this.scoped = scoped;
        this.venues = venues;
        this.enabled = enabled;
    }

    public Result check(String strategyId, String accountId, String venueId, String venueType) {
        if (!enabled) return new Result(true, "");
        ScopedReconciliationService.State account = scoped.checkAccount(accountId);
        if (account == null || !account.passed()) {
            return new Result(false, "ACCOUNT reconciliation: "
                + (account == null ? "no status for " + accountId
                : account.issues().toString()));
        }
        if (strategyId != null && !strategyId.isBlank()) {
            ScopedReconciliationService.State strategy = scoped.check(strategyId);
            if (!strategy.passed()) {
                return new Result(false, "STRATEGY reconciliation: "
                    + strategy.issues().toString());
            }
        }
        VenueReconciler.Result venue = venues.check(venueId, accountId, venueType);
        if (!venue.passed()) {
            return new Result(false, "VENUE reconciliation scope=" + venue.scope()
                + ": " + venue.differences());
        }
        return new Result(true, "");
    }
}
