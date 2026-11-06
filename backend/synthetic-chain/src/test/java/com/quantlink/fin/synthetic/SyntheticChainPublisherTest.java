package com.quantlink.fin.synthetic;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyntheticChainPublisherTest {
    @Test
    void publishesSyntheticChainOverAeron() {
        SyntheticChainConfig config = new SyntheticChainConfig(
            "au2612", List.of(YearMonth.of(2026, 12)), 20.0, 5, 1000, 0.02, 1,
            0.18, -0.15, 0.02, 0.02, 2
        );
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(
            config, 918.42, LocalDate.of(2026, 11, 6));

        try (AeronHarness harness = new AeronHarness();
             MarketDataSubscriber subscriber = new MarketDataSubscriber(harness.aeron());
             SyntheticChainPublisher publisher = new SyntheticChainPublisher(harness.aeron())) {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (!subscriber.isConnected() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(subscriber.isConnected());

            publisher.publish(chain, 1_760_000_000_000_000_000L);
            List<MarketDataMessage> received = new ArrayList<>();
            deadline = System.nanoTime() + 5_000_000_000L;
            while (received.size() < chain.size() && System.nanoTime() < deadline) {
                subscriber.poll(received::add, 10);
            }

            assertEquals(chain.size(), received.size());
            assertTrue(received.stream().allMatch(MarketDataMessage::synthetic));
            assertEquals(chain.get(0).instrumentId(), received.get(0).instrumentId());
            assertTrue(received.get(0).bidPrices()[0] > 0);
            assertTrue(received.get(0).askPrices()[0] > received.get(0).bidPrices()[0]);
        }
    }
}
