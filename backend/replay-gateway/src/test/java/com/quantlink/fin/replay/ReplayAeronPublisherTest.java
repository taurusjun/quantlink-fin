package com.quantlink.fin.replay;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayAeronPublisherTest {
    @Test
    void replaysFixtureOverAeron() throws Exception {
        Path fixture = Path.of("../../tests/fixtures/u50_sample.csv");
        try (AeronHarness harness = new AeronHarness();
             MarketDataSubscriber subscriber = new MarketDataSubscriber(harness.aeron());
             ReplayAeronPublisher publisher = new ReplayAeronPublisher(harness.aeron())) {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (!subscriber.isConnected() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(subscriber.isConnected(), "Aeron subscription not connected");

            List<MarketDataMessage> received = new ArrayList<>();
            ReplayStats stats = publisher.replay(fixture, Set.of(), 10);
            deadline = System.nanoTime() + 5_000_000_000L;
            while (received.size() < 10 && System.nanoTime() < deadline) {
                subscriber.poll(received::add, 10);
            }

            assertEquals(10, stats.total());
            assertEquals(10, received.size());
            assertEquals("ad2604C26200", received.get(0).instrumentId());
            assertFalse(received.get(0).synthetic());
            assertTrue(received.get(0).bidPrices()[0] > 0);
        }
    }
}
