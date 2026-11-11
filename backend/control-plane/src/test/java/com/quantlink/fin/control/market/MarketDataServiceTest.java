package com.quantlink.fin.control.market;

import com.quantlink.fin.control.telemetry.TelemetryService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

class MarketDataServiceTest {
    private final MarketDataService service = new MarketDataService(
        mock(MarketDataBroadcaster.class), mock(IndicatorEngine.class),
        mock(TelemetryService.class), false, "SHADOW", 10);

    @Test
    void scopedTicksDoNotBleedAcrossCounterparties() {
        service.accept(tick("au2612", 100.0), "SIMVENUE", "SHFE");
        service.accept(tick("au2612", 200.0), "SIMSHENGLI", "SHFE");

        assertEquals(100.0, service.tick("SIMVENUE", "SHFE", "au2612").lastPrice());
        assertEquals(200.0, service.tick("SIMSHENGLI", "SHFE", "au2612").lastPrice());
        assertNull(service.tick("SIMNOW", "SHFE", "au2612"));
    }

    @Test
    void ctpSentinelPricesAreSanitizedBeforeBroadcastAndStorage() {
        // CTP publishes DBL_MAX for an empty ask side; it must never reach the
        // venue cache or the WebSocket payload.
        double sentinel = Double.MAX_VALUE;
        MarketDataService.Tick raw = new MarketDataService.Tick(
            "ag2612", sentinel, 37352.0, sentinel, 1373, 0,
            System.currentTimeMillis(), "aeron", sentinel,
            new double[]{37352.0, sentinel, sentinel, sentinel, sentinel},
            new int[]{1373, 0, 0, 0, 0},
            new double[]{sentinel, sentinel, sentinel, sentinel, sentinel},
            new int[]{0, 0, 0, 0, 0});

        service.accept(raw, "SIMSHENGLI", "SHFE");

        MarketDataService.Tick stored = service.tick("SIMSHENGLI", "SHFE", "ag2612");
        assertEquals(0.0, stored.lastPrice());
        assertEquals(37352.0, stored.bidPrice());
        assertEquals(0.0, stored.askPrice());
        assertEquals(37352.0, stored.bidPrices()[0]);
        assertEquals(0.0, stored.bidPrices()[1]);
        assertEquals(0.0, stored.askPrices()[0]);
        assertEquals(0.0, stored.changePct());
    }

    @Test
    void olderTickDoesNotReplaceNewerVenueTick() {
        long now = System.currentTimeMillis();
        service.accept(tickAt("ag2612", 100.0, now), "SIMVENUE", "SHFE");
        // SimVenue replays historical ticks; a late replay must not roll the
        // venue cache back by minutes.
        service.accept(tickAt("ag2612", 50.0, now - 600_000), "SIMVENUE", "SHFE");

        MarketDataService.Tick stored = service.tick("SIMVENUE", "SHFE", "ag2612");
        assertEquals(100.0, stored.lastPrice());
        assertEquals(now, stored.timestampMs());

        service.accept(tickAt("ag2612", 101.0, now + 1_000), "SIMVENUE", "SHFE");
        assertEquals(101.0, service.tick("SIMVENUE", "SHFE", "ag2612").lastPrice());
    }

    @Test
    void tickWithOnlySentinelValuesIsDropped() {
        double sentinel = Double.MAX_VALUE;
        MarketDataService.Tick raw = new MarketDataService.Tick(
            "au2701", sentinel, sentinel, sentinel, 0, 0,
            System.currentTimeMillis(), "aeron", sentinel);

        service.accept(raw, "SIMSHENGLI", "SHFE");

        assertNull(service.tick("SIMSHENGLI", "SHFE", "au2701"));
    }

    private static MarketDataService.Tick tick(String instrument, double price) {
        return tickAt(instrument, price, System.currentTimeMillis());
    }

    private static MarketDataService.Tick tickAt(String instrument, double price, long ts) {
        return new MarketDataService.Tick(instrument, price, price - 0.01, price + 0.01,
            1, 1, ts, "external-venue", 0);
    }
}
