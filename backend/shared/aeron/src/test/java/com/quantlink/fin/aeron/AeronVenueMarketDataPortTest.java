package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AeronVenueMarketDataPortTest {
    @TempDir
    Path temp;

    @Test
    void deliversVenueScopedEnvelopeFromAeron() throws Exception {
        try (MediaDriver driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                .aeronDirectoryName(temp.resolve("driver").toString())
                .dirDeleteOnStart(true)
                .dirDeleteOnShutdown(true)
                .threadingMode(ThreadingMode.DEDICATED));
             Aeron aeron = Aeron.connect(new Aeron.Context()
                 .aeronDirectoryName(temp.resolve("driver").toString()));
             Publication publication = aeron.addPublication("aeron:ipc", 1201);
             AeronVenueMarketDataPort port =
                 new AeronVenueMarketDataPort(aeron, "aeron:ipc", 1201)) {
            CountDownLatch received = new CountDownLatch(1);
            CountDownLatch gapReceived = new CountDownLatch(1);
            AtomicReference<MarketDataEnvelope> envelope = new AtomicReference<>();
            AtomicReference<VenuePorts.MarketDataGap> gap = new AtomicReference<>();
            port.subscribe("SIMNOW", "au2612", value -> {
                envelope.set(value);
                received.countDown();
            }, value -> {
                gap.set(value);
                gapReceived.countDown();
            });

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!publication.isConnected() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(publication.isConnected(), "publication not connected");

            offer(publication, 9, deadline);
            assertTrue(received.await(5, TimeUnit.SECONDS), "no venue callback");
            assertEquals("SIMNOW", envelope.get().venueId());
            assertEquals("au2612", envelope.get().instrumentId());
            assertEquals(9, envelope.get().seq());
            assertEquals(77, envelope.get().sourceSessionId());
            assertEquals(0, port.decodeFailureCount());

            offer(publication, 11, deadline);
            assertTrue(gapReceived.await(5, TimeUnit.SECONDS), "no gap callback");
            assertEquals(11, gap.get().actualSeq());
            assertTrue(port.health("SIMNOW").gapCount() >= 1);

            port.resetGap("SIMNOW", "au2612");
            offer(publication, 12, deadline);
            long dataDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (envelope.get().seq() < 12 && System.nanoTime() < dataDeadline) {
                Thread.sleep(10);
            }
            assertEquals(12, envelope.get().seq());
        }
    }

    private static void offer(Publication publication, long seq, long deadline) throws Exception {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        MarketDataMessage legacy = new MarketDataMessage("au2612", 123, 918.42, 1, 2,
            new double[]{918.40}, new int[]{1}, new double[]{918.44}, new int[]{1}, false);
        int length = MarketDataCodec.encodeV2(legacy, "SIMNOW", "SHFE",
            77, 3, seq, 456, "SHADOW", buffer, 0);
        while (publication.offer(buffer, 0, length) < 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }
}
