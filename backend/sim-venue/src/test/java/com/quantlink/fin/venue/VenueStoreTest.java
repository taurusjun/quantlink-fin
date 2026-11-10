package com.quantlink.fin.venue;

import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class VenueStoreTest {
    @TempDir
    Path temp;

    @Test
    void snapshotSurvivesRestart() throws Exception {
        Path snapshot = temp.resolve("snapshot.json");
        Path journal = temp.resolve("journal.jsonl");
        VenueStore store = new VenueStore(snapshot, journal);
        SimExchange exchange = new SimExchange(1_000_000, 0.0001);
        exchange.submitOrder(new SimOrderRequest(42L, "ag2612", SimSide.BUY,
            11800, 1, false, SimTimeInForce.DAY, "req-1", "PAIR", "SIMLOCAL-001", "OPEN"),
            1L);
        store.save(VenueStore.capture("SIMLOCAL-001", 1, exchange));

        VenueStore recovered = new VenueStore(snapshot, journal);
        VenueSnapshot state = recovered.load();
        assertNotNull(state);
        assertEquals(1, state.sequence());
        assertEquals(1, state.orders().size());
        assertEquals(42L, state.orders().get(0).clientOrderId());

        SimExchange restored = new SimExchange(1, 0.0001);
        VenueStore.restore(restored, state);
        assertEquals(1, restored.openOrders().size());
        assertEquals(1_000_000, restored.cash(), 0.0001);
    }

    @Test
    void snapshotPreservesPositionBuckets() throws Exception {
        Path snapshot = temp.resolve("snapshot-buckets.json");
        Path journal = temp.resolve("journal-buckets.jsonl");
        VenueStore store = new VenueStore(snapshot, journal);
        SimExchange exchange = new SimExchange(1_000_000, 0.0001);
        exchange.seedPosition("au2612", 5, 100.0, 12.0, 2, 0, 3, 0);
        store.save(VenueStore.capture("SIMVENUE-001", 1, exchange));

        VenueStore recovered = new VenueStore(snapshot, journal);
        SimExchange restored = new SimExchange(1_000_000, 0.0001);
        VenueStore.restore(restored, recovered.load());

        var position = restored.position("au2612");
        assertEquals(5, position.netQty());
        assertEquals(2, position.todayLong());
        assertEquals(0, position.todayShort());
        assertEquals(3, position.yesterdayLong());
        assertEquals(0, position.yesterdayShort());
    }

    @Test
    void legacySnapshotWithoutBucketsRestoresAsToday() throws Exception {
        Path snapshot = temp.resolve("snapshot-v1.json");
        Path journal = temp.resolve("journal-v1.jsonl");
        Files.writeString(snapshot, """
            {"version":1,"sequence":1,"accountId":"SIMVENUE-001",
             "cash":999900.0,"fees":0.0,
             "positions":[{"instrumentId":"au2612","netQty":2,
                           "avgPrice":100.0,"realisedPnl":0.0}],
             "orders":[]}
            """);

        VenueStore store = new VenueStore(snapshot, journal);
        SimExchange restored = new SimExchange(1_000_000, 0.0001);
        VenueStore.restore(restored, store.load());

        var position = restored.position("au2612");
        assertEquals(2, position.netQty());
        assertEquals(2, position.todayLong());
        assertEquals(0, position.todayShort());
        assertEquals(0, position.yesterdayLong());
    }

    @Test
    void journalSequenceGapIsReported() throws Exception {
        Path snapshot = temp.resolve("snapshot-gap.json");
        Path journal = temp.resolve("journal-gap.jsonl");
        VenueStore store = new VenueStore(snapshot, journal);
        SimExchange exchange = new SimExchange(1_000_000, 0.0001);
        store.save(VenueStore.capture("SIMLOCAL-001", 1, exchange));
        store.save(VenueStore.capture("SIMLOCAL-001", 3, exchange));

        VenueStore recovered = new VenueStore(snapshot, journal);
        VenueSnapshot state = recovered.load();
        assertEquals(3, state.sequence());
        assertEquals(1, recovered.sequenceGap());
    }
}
