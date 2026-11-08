package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.SimLocalVenueReconciler;
import com.quantlink.fin.control.market.SimVenueReconciler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/reconciliation")
public class VenueReconciliationController {
    private final SimLocalVenueReconciler simLocal;
    private final SimVenueReconciler simVenue;

    public VenueReconciliationController(SimLocalVenueReconciler simLocal,
                                         SimVenueReconciler simVenue) {
        this.simLocal = simLocal;
        this.simVenue = simVenue;
    }

    @GetMapping("/venue")
    public Map<String, Object> venue() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("simLocal", simLocal.check());
        out.put("simVenue", simVenue.check());
        return out;
    }
}
