package com.quantlink.fin.control.market;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VenueReconciliationRouterTest {
    @Test
    void selectsByCapabilityNotVenueLiteral() {
        SimVenueReconciler simVenue = mock(SimVenueReconciler.class);
        SimLocalVenueReconciler simLocal = mock(SimLocalVenueReconciler.class);
        CtpVenueReconciler ctp = mock(CtpVenueReconciler.class);
        VenueReconciler.Result ok = new VenueReconciler.Result(true, "OK", true, 0, 0, java.util.List.of());
        when(simVenue.check()).thenReturn(ok);
        when(simLocal.check()).thenReturn(ok);
        when(ctp.check("TEST-001")).thenReturn(ok);
        VenueReconciliationRouter router =
            new VenueReconciliationRouter(simVenue, simLocal, ctp, "SIMVENUE-001");

        assertSame(ok, router.check("ANY", "SIMVENUE-001", "SIM"));
        assertSame(ok, router.check("ANY", "OTHER", "SIM"));
        assertSame(ok, router.check("ANY", "TEST-001", "CTP"));
        verify(simVenue).check();
        verify(simLocal).check();
        verify(ctp).check("TEST-001");
    }
}
