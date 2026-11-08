package com.quantlink.fin.control.market;

import java.util.List;

/** Common result shape for venue-vs-control-plane reconciliation. */
public interface VenueReconciler {
    record Result(boolean passed, String scope, boolean available,
                  int localOrders, int venueOrders, List<String> differences) {
        public Result {
            differences = differences == null ? List.of() : List.copyOf(differences);
        }
    }

    Result check();
}
