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
    void healthPortExposesSessionAndFencing() {
        VenuePorts.VenueHealthPort port = (venueId, accountId, orsId) ->
            new VenuePorts.VenueSession(venueId, accountId, orsId, 77, 3, 1001,
                "READY", Instant.now());
        VenuePorts.VenueSession session = port.session("SIMNOW", "TEST-001", "ors-1");
        assertEquals(77, session.sourceSessionId());
        assertEquals(1001, session.fencingToken());
    }
}
