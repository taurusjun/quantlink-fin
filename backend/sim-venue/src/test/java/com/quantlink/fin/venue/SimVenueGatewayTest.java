package com.quantlink.fin.venue;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.VenueExecutionCodec;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimVenueGatewayTest {
    @TempDir
    Path temp;

    @Test
    void orderFlowsAcrossConfiguredChannelsAndPersists() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            String channel = "aeron:ipc";
            int orderStream = 3120;
            int cancelStream = 3121;
            int updateStream = 3122;
            int tradeStream = 3123;
            VenueStore store = new VenueStore(
                temp.resolve("snapshot.json"), temp.resolve("journal.jsonl"));
            SimExchange exchange = new SimExchange(1_000_000, 0);
            SimVenueGateway.Config config = new SimVenueGateway.Config(
                "SIMVENUE-TEST", "TEST-ACCOUNT", "", 0,
                channel, orderStream, channel, cancelStream,
                channel, updateStream, channel, tradeStream,
                channel, 1001, 2014, 2018, 4120,
                temp.resolve("snapshot.json"), temp.resolve("journal.jsonl"),
                temp.resolve("health.json"));

            try (SimVenueGateway gateway = new SimVenueGateway(aeron, exchange, store, config);
                 MarketDataPublisher md = new MarketDataPublisher(aeron, channel, 1001);
                 Publication orderPublisher = aeron.addPublication(channel, orderStream);
                 Publication cancelPublisher = aeron.addPublication(channel, cancelStream);
                 Subscription updateSub = aeron.addSubscription(channel, updateStream);
                 Subscription tradeSub = aeron.addSubscription(channel, tradeStream)) {
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(gateway.isConnected() && orderPublisher.isConnected()
                    && cancelPublisher.isConnected()
                    && updateSub.isConnected() && tradeSub.isConnected())
                    && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(gateway.isConnected());

                md.publish(new MarketDataMessage(
                    "ag2612", 1L, 11801, 0, 0,
                    new double[]{11800, 11799, 0, 0, 0}, new int[]{10, 10, 0, 0, 0},
                    new double[]{11802, 11803, 0, 0, 0}, new int[]{10, 10, 0, 0, 0},
                    false));

                UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
                long submittedAt = System.currentTimeMillis();
                int length = SimOrderCodec.encodeRequest(
                    new SimOrderRequest(9001L, "ag2612", SimSide.BUY, 11802, 1,
                        false, SimTimeInForce.DAY, "req-9001", "PAIR", "TEST-ACCOUNT", "OPEN"),
                    buffer, 0);
                while (orderPublisher.offer(buffer, 0, length) < 0) {
                    gateway.poll(10);
                }

                List<SimOrderUpdate> updates = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (updates.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, len, header) ->
                        updates.add(SimOrderCodec.decodeUpdate(b, offset, len)), 10);
                }
                assertEquals(1, updates.size());
                assertEquals(SimOrderStatus.FILLED, updates.get(0).status());
                List<Long> fillTimes = new ArrayList<>();
                while (fillTimes.isEmpty() && System.nanoTime() < deadline) {
                    tradeSub.poll((b, offset, len, header) ->
                        fillTimes.add(VenueExecutionCodec.decodeTrade(b, offset).timestampNanos() / 1_000_000L), 10);
                }
                assertEquals(1, fillTimes.size());
                assertTrue(fillTimes.getFirst() >= submittedAt && fillTimes.getFirst() <= System.currentTimeMillis());
                assertTrue(store.latest() != null && store.latest().sequence() == 1);
                assertEquals(1, store.latest().positions().size());

                // A retried request with the same clientOrderId must not refill
                // or create a second journal entry.
                while (orderPublisher.offer(buffer, 0, length) < 0) {
                    gateway.poll(10);
                }
                long duplicateDeadline = System.nanoTime() + 2_000_000_000L;
                while (System.nanoTime() < duplicateDeadline) {
                    gateway.poll(10);
                }
                assertEquals(1, store.latest().sequence());
            }
        }
    }
    @Test
    void persistenceFailureIsVisibleInHealth() throws Exception {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            String channel = "aeron:ipc";
            Path journalDir = temp.resolve("journal-is-a-directory");
            Files.createDirectories(journalDir);
            Path health = temp.resolve("health-persist-error.json");
            VenueStore store = new VenueStore(temp.resolve("snapshot-persist-error.json"), journalDir);
            SimVenueGateway.Config config = new SimVenueGateway.Config(
                "SIMVENUE-PERSIST", "TEST-ACCOUNT", "", 0,
                channel, 4220, channel, 4221,
                channel, 4222, channel, 4223,
                channel, 1001, 2014, 2018, 4120,
                temp.resolve("snapshot-persist-error.json"), journalDir, health);
            try (SimVenueGateway gateway = new SimVenueGateway(
                    aeron, new SimExchange(1_000_000, 0), store, config);
                 Publication orders = aeron.addPublication(channel, 4220);
                 Subscription updates = aeron.addSubscription(channel, 4222)) {
                while (!orders.isConnected() || !updates.isConnected()) {
                    gateway.poll(10);
                }
                UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
                int length = SimOrderCodec.encodeRequest(
                    new SimOrderRequest(9901L, "ag2612", SimSide.BUY, 1, 1,
                        false, SimTimeInForce.DAY, "req-9901", "PAIR", "TEST-ACCOUNT", "OPEN"),
                    buffer, 0);
                while (orders.offer(buffer, 0, length) < 0) {
                    gateway.poll(10);
                }
                long deadline = System.nanoTime() + 3_000_000_000L;
                while (System.nanoTime() < deadline) {
                    gateway.poll(10);
                    Thread.sleep(20);
                }
                String json = Files.readString(health);
                assertTrue(json.contains("\"persistenceErrors\":1"), json);
                assertTrue(json.contains("\"lastPersistenceError\""), json);
            }
        }
    }

    @Test
    void publicationBackpressureIsBoundedAndVisibleInHealth() throws Exception {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            String channel = "aeron:ipc";
            Path health = temp.resolve("health-backpressure.json");
            VenueStore store = new VenueStore(temp.resolve("snapshot-backpressure.json"),
                temp.resolve("journal-backpressure.jsonl"));
            SimVenueGateway.Config config = new SimVenueGateway.Config(
                "SIMVENUE-BACKPRESSURE", "TEST-ACCOUNT", "", 0,
                channel, 4320, channel, 4321,
                channel, 4322, channel, 4323,
                channel, 1001, 2014, 2018, 4120,
                temp.resolve("snapshot-backpressure.json"),
                temp.resolve("journal-backpressure.jsonl"), health);
            try (SimVenueGateway gateway = new SimVenueGateway(
                    aeron, new SimExchange(1_000_000, 0), store, config);
                 Publication orders = aeron.addPublication(channel, 4320)) {
                while (!orders.isConnected()) {
                    gateway.poll(10);
                }
                UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
                int length = SimOrderCodec.encodeRequest(
                    new SimOrderRequest(9911L, "ag2612", SimSide.BUY, 1, 1,
                        false, SimTimeInForce.DAY, "req-9911", "PAIR", "TEST-ACCOUNT", "OPEN"),
                    buffer, 0);
                while (orders.offer(buffer, 0, length) < 0) {
                    gateway.poll(10);
                }
                long deadline = System.nanoTime() + 7_000_000_000L;
                while (System.nanoTime() < deadline) {
                    gateway.poll(10);
                    Thread.sleep(20);
                }
                String json = Files.readString(health);
                assertTrue(json.contains("\"backpressureEvents\":1"), json);
                assertTrue(json.contains("\"ordersReceived\":1"), json);
            }
        }
    }

}
