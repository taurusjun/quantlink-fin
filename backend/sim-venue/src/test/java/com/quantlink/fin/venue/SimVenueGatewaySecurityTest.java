package com.quantlink.fin.venue;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestV2Encoder;
import com.quantlink.fin.sbe.OrderType;
import com.quantlink.fin.sbe.Side;
import com.quantlink.fin.sbe.TimeInForce;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimOrderUpdate;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimVenueGatewaySecurityTest {
    @TempDir
    Path temp;

    @Test
    void rejectsWrongAccountAndFencingBeforeMatching() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            String channel = "aeron:ipc";
            VenueStore store = new VenueStore(
                temp.resolve("snapshot.json"), temp.resolve("journal.jsonl"));
            SimVenueGateway.Config config = new SimVenueGateway.Config(
                "SIMVENUE-SECURITY", "TEST-ACCOUNT", "AGENT-1", 7,
                channel, 4120, channel, 4121,
                channel, 4122, channel, 4123,
                channel, 1001, 2014, 2018, 4120,
                temp.resolve("snapshot.json"), temp.resolve("journal.jsonl"),
                temp.resolve("health.json"));

            try (SimVenueGateway gateway = new SimVenueGateway(
                    aeron, new SimExchange(1_000_000, 0), store, config);
                 Publication orders = aeron.addPublication(channel, 4120);
                 Subscription updates = aeron.addSubscription(channel, 4122)) {
                UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);

                while (!orders.isConnected() || !updates.isConnected()) {
                    gateway.poll(10);
                }

                // Wrong account is rejected and must not persist a venue order.
                send(orders, buffer, 81L, "OTHER", "AGENT-1", 7);
                assertEquals(SimOrderStatus.REJECTED, awaitUpdate(gateway, updates).status());
                assertNull(store.latest());

                // Wrong fencing token is rejected.
                send(orders, buffer, 82L, "TEST-ACCOUNT", "AGENT-1", 6);
                assertEquals(SimOrderStatus.REJECTED, awaitUpdate(gateway, updates).status());
                assertNull(store.latest());

                // Correct ownership is accepted.
                send(orders, buffer, 83L, "TEST-ACCOUNT", "AGENT-1", 7);
                assertEquals(SimOrderStatus.OPEN, awaitUpdate(gateway, updates).status());
                assertTrue(store.latest() != null && store.latest().sequence() == 1);
            }
        }
    }

    private static void send(Publication publication, UnsafeBuffer buffer, long id,
                             String account, String agent, long fencing) {
        int length = new OrderRequestV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(id)
            .instrumentId("ag2612")
            .side(Side.BUY)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(1)
            .qty(1)
            .accountId(account)
            .targetAgentId(agent)
            .fencingToken(fencing)
            .requestId("req-" + id)
            .strategyKey("SECURITY")
            .timestamp(System.nanoTime())
            .encodedLength();
        while (publication.offer(buffer, 0, length) < 0) {
            Thread.onSpinWait();
        }
    }

    private static SimOrderUpdate awaitUpdate(SimVenueGateway gateway, Subscription updates) {
        List<SimOrderUpdate> found = new ArrayList<>();
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (found.isEmpty() && System.nanoTime() < deadline) {
            gateway.poll(10);
            updates.poll((buffer, offset, length, header) ->
                found.add(SimOrderCodec.decodeUpdate(buffer, offset, length)), 10);
        }
        assertTrue(!found.isEmpty(), "no order update received");
        return found.get(0);
    }
}
