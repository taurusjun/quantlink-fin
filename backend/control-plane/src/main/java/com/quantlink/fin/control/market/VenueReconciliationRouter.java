package com.quantlink.fin.control.market;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Selects a reconciler from venue type/account capability, never a literal venueId. */
@Service
public class VenueReconciliationRouter {
    private final SimVenueReconciler simVenue;
    private final SimLocalVenueReconciler simLocal;
    private final CtpVenueReconciler ctp;
    private final String simVenueAccount;

    public VenueReconciliationRouter(SimVenueReconciler simVenue,
                                     SimLocalVenueReconciler simLocal,
                                     CtpVenueReconciler ctp,
                                     @Value("${qf.recon.simvenue.account:SIMVENUE-001}")
                                     String simVenueAccount) {
        this.simVenue = simVenue;
        this.simLocal = simLocal;
        this.ctp = ctp;
        this.simVenueAccount = simVenueAccount;
    }

    public VenueReconciler.Result check(String venueId, String accountId, String venueType) {
        if ("SIM".equalsIgnoreCase(venueType)) {
            return simVenueAccount.equals(accountId) ? simVenue.check() : simLocal.check();
        }
        return ctp.check(accountId);
    }
}
