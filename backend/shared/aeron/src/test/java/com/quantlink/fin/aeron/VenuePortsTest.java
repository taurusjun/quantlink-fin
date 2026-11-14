package com.quantlink.fin.aeron;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VenuePortsTest {
    private static final VenuePorts.VenueDescriptor SIMNOW =
        new VenuePorts.VenueDescriptor("SIMNOW",
            Set.of(VenuePorts.Capability.MD, VenuePorts.Capability.ORDER));
    private static final VenuePorts.VenueDescriptor SIMVENUE =
        new VenuePorts.VenueDescriptor("SIMVENUE",
            Set.of(VenuePorts.Capability.MD, VenuePorts.Capability.ORDER,
                VenuePorts.Capability.REPLAY));

    @Test
    void registryIsFailClosedAndCapabilityFiltered() {
        VenuePorts.InMemoryRegistry registry =
            new VenuePorts.InMemoryRegistry(List.of(SIMNOW, SIMVENUE));
        assertEquals("SIMNOW", registry.require("SIMNOW").venueId());
        assertEquals(1, registry.list(VenuePorts.Capability.REPLAY).size());
        assertThrows(IllegalArgumentException.class, () -> registry.require("UNKNOWN"));
        assertFalse(registry.list(VenuePorts.Capability.OPTION_CHAIN).iterator().hasNext());
    }

    @Test
    void executionSubmissionIsAsyncAndDoesNotClaimFill() {
        VenuePorts.VenueExecutionPort port = new VenuePorts.VenueExecutionPort() {
            @Override
            public VenuePorts.OrderSubmission submit(OrderRequestEnvelope request) {
                return new VenuePorts.OrderSubmission(request.requestId(), true);
            }

            @Override
            public VenuePorts.CancelSubmission cancel(CancelRequestEnvelope request) {
                return new VenuePorts.CancelSubmission(request.requestId(), true);
            }

            @Override
            public AutoCloseable subscribe(String venueId, VenuePorts.ExecutionSink sink) {
                return () -> {
                };
            }
        };
        VenuePorts.OrderSubmission submission = port.submit(new OrderRequestEnvelope(
            "SIMNOW", "SHFE", "TEST-001", "book", "ors-1", "s", "req-1",
            "SHADOW", 1, "au2612", "B", "OPEN", "LIMIT", "DAY", 1, 1,
            1, 1, 1, 1, 1, 1, 1));
        assertTrue(submission.acceptedForPublication());
        assertEquals("req-1", submission.requestId());
    }

    @Test
    void accountSnapshotCarriesStaleFlag() {
        Instant asOf = Instant.parse("2026-11-12T12:00:00Z");
        VenuePorts.Snapshot<VenuePorts.AccountSnapshot> snapshot =
            new VenuePorts.Snapshot<>(
                new VenuePorts.AccountSnapshot("TEST-001", 1, 1, asOf), asOf, true);
        assertTrue(snapshot.stale());
        assertEquals("TEST-001", snapshot.value().accountId());
    }

    @Test
    void marketDataPortIsVenueScopedCallback() {
        VenuePorts.VenueMarketDataPort port = (venueId, instrumentId, sink) -> {
            assertEquals("SIMNOW", venueId);
            assertEquals("au2612", instrumentId);
            sink.accept(new MarketDataEnvelope("SIMNOW", "SHFE", "au2612",
                77, 3, 1, 1, 1, "SHADOW", 0, "", 0, 0, "",
                false, 918.42, 1, 2,
                new double[]{918.40}, new int[]{1},
                new double[]{918.44}, new int[]{1}));
            return () -> {
            };
        };
        port.subscribe("SIMNOW", "au2612", envelope -> {
            assertEquals("SIMNOW", envelope.venueId());
            assertEquals(77, envelope.sourceSessionId());
            assertEquals(1, envelope.seq());
        });
    }

    @Test
    void fullPositionSnapshotCarriesTodayYesterdayAndSource() {
        Instant asOf = Instant.parse("2026-11-14T01:00:00Z");
        VenuePorts.PositionSnapshot position = new VenuePorts.PositionSnapshot(
            "SIMNOW", "SHFE", "TEST-001", "au2612", 3, 1, 2, 0, 1, 1,
            918.4, 918.2, 919.0, 917.8, "SHADOW", "snap-1", "CTP", asOf);
        assertEquals(2, position.netQty());
        assertEquals(2, position.todayLong());
        assertEquals(1, position.yesterdayShort());
        assertEquals("CTP", position.source());
        VenuePorts.Snapshot<VenuePorts.PositionSnapshot> snapshot =
            new VenuePorts.Snapshot<>(position, asOf, false, 15_000,
                "2026-11-14", "snap-1", "CTP");
        assertEquals(15_000, snapshot.staleAfterMs());
        assertEquals("2026-11-14", snapshot.tradingDay());
    }

    @Test
    void healthPortExposesSessionAndFencing() {
        VenuePorts.VenueHealthPort port = (venueId, accountId, orsId) ->
            new VenuePorts.VenueSession(venueId, accountId, orsId, 77, 3, 1001,
                "READY", Instant.now());
        VenuePorts.VenueSession session = port.session("SIMNOW", "TEST-001", "ors-1");
        assertEquals(77, session.sourceSessionId());
        assertEquals(1001, session.fencingToken());
    }
}
