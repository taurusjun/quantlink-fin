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
    private final SimLocalVenueReconciler simLocal;
    private final SimVenueReconciler simVenue;
    private final CtpVenueReconciler ctp;
    private final boolean enabled;

    public ReconciliationGateService(
        ScopedReconciliationService scoped,
        SimLocalVenueReconciler simLocal,
        SimVenueReconciler simVenue,
        CtpVenueReconciler ctp,
        @Value("${qf.recon.gate.enabled:true}") boolean enabled) {
        this.scoped = scoped;
        this.simLocal = simLocal;
        this.simVenue = simVenue;
        this.ctp = ctp;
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
        boolean simulated = "SIM".equalsIgnoreCase(venueType);
        VenueReconciler.Result venue;
        if ("SIMVENUE".equalsIgnoreCase(venueId)) {
            venue = simVenue.check();
        } else if (simulated) {
            venue = simLocal.check();
        } else {
            venue = ctp.check(accountId);
        }
        if (!venue.passed()) {
            return new Result(false, "VENUE reconciliation scope=" + venue.scope()
                + ": " + venue.differences());
        }
        return new Result(true, "");
    }
}
