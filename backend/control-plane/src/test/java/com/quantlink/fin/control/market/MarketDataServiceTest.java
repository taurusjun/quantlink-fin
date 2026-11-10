package com.quantlink.fin.control.market;

import com.quantlink.fin.control.telemetry.TelemetryService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

class MarketDataServiceTest {
    private final MarketDataService service = new MarketDataService(
        mock(MarketDataBroadcaster.class), mock(IndicatorEngine.class),
        mock(SimExchangeService.class), mock(TelemetryService.class), false, 10);

    @Test
    void scopedTicksDoNotBleedAcrossCounterparties() {
        service.accept(tick("au2612", 100.0), "SIMVENUE", "SHFE");
        service.accept(tick("au2612", 200.0), "SIMLOCAL", "SHFE");

        assertEquals(100.0, service.tick("SIMVENUE", "SHFE", "au2612").lastPrice());
        assertEquals(200.0, service.tick("SIMLOCAL", "SHFE", "au2612").lastPrice());
        assertNull(service.tick("SIMNOW", "SHFE", "au2612"));
    }

    private static MarketDataService.Tick tick(String instrument, double price) {
        return new MarketDataService.Tick(instrument, price, price - 0.01, price + 0.01,
            1, 1, System.currentTimeMillis(), "external-venue", 0);
    }
}
