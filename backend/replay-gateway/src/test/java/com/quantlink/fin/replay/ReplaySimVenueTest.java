package com.quantlink.fin.replay;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import com.quantlink.fin.venue.SimVenueGateway;
import com.quantlink.fin.venue.VenueStore;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplaySimVenueTest {
    private static final Path FIXTURE = Path.of("../../tests/fixtures/u50_sample.csv");

    @TempDir
    Path temp;

    @Test
    void historicalTickReplayFillsAtSimVenue() throws Exception {
        String channel = "aeron:ipc";
        int mdStream = 3250;
        int orderStream = 3251;
        int cancelStream = 3252;
        int updateStream = 3253;
        int tradeStream = 3254;

        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            VenueStore store = new VenueStore(
                temp.resolve("snapshot.json"), temp.resolve("journal.jsonl"));
            SimVenueGateway.Config config = new SimVenueGateway.Config(
                "SIMVENUE-TEST", "TEST-ACCOUNT", "", 0,
                channel, orderStream, channel, cancelStream,
                channel, updateStream, channel, tradeStream,
                channel, mdStream, 2014, 2018, 3255,
                temp.resolve("snapshot.json"), temp.resolve("journal.jsonl"),
                temp.resolve("health.json"));

            try (SimVenueGateway gateway = new SimVenueGateway(
                     aeron, new SimExchange(1_000_000, 0), store, config);
                 ReplayAeronPublisher replay = new ReplayAeronPublisher(aeron, channel, mdStream);
                 Publication orders = aeron.addPublication(channel, orderStream);
                 Publication cancels = aeron.addPublication(channel, cancelStream);
                 Subscription updates = aeron.addSubscription(channel, updateStream);
                 Subscription trades = aeron.addSubscription(channel, tradeStream)) {
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(gateway.isConnected() && orders.isConnected() && cancels.isConnected()
                    && updates.isConnected() && trades.isConnected())
                    && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(gateway.isConnected(), "replay venue not connected");

                new U50CsvReplayReader(FIXTURE, Set.of("ad2605"), 0)
                    .replay(replay::publish);
                for (int i = 0; i < 20; i++) {
                    gateway.poll(10);
                }

                UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
                int length = SimOrderCodec.encodeRequest(
                    new SimOrderRequest(9101L, "ad2605", SimSide.BUY, 23810.0, 1,
                        false, SimTimeInForce.DAY, "replay-9101", "REPLAY",
                        "TEST-ACCOUNT", "OPEN"), buffer, 0);
                while (orders.offer(buffer, 0, length) < 0) {
                    gateway.poll(10);
                }

                List<SimOrderUpdate> received = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (received.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updates.poll((b, offset, len, header) ->
                        received.add(SimOrderCodec.decodeUpdate(b, offset, len)), 10);
                }

                assertEquals(1, received.size());
                assertEquals(SimOrderStatus.FILLED, received.get(0).status());
                assertEquals(23810.0, received.get(0).avgPrice(), 1e-9);
                assertEquals(1, store.latest().positions().get(0).netQty());
            }
        }
    }
}
