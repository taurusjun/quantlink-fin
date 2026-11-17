package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AeronUdpLoopbackTest {
    @TempDir
    Path temp;

    @Test
    void twoMediaDriversCommunicateOverUdp() throws Exception {
        Path dirA = temp.resolve("driver-a");
        Path dirB = temp.resolve("driver-b");
        try (MediaDriver driverA = MediaDriver.launchEmbedded(new MediaDriver.Context()
                .aeronDirectoryName(dirA.toString())
                .dirDeleteOnStart(true)
                .dirDeleteOnShutdown(true)
                .threadingMode(ThreadingMode.DEDICATED));
             MediaDriver driverB = MediaDriver.launchEmbedded(new MediaDriver.Context()
                .aeronDirectoryName(dirB.toString())
                .dirDeleteOnStart(true)
                .dirDeleteOnShutdown(true)
                .threadingMode(ThreadingMode.DEDICATED));
             Aeron a = Aeron.connect(new Aeron.Context().aeronDirectoryName(dirA.toString()));
             Aeron b = Aeron.connect(new Aeron.Context().aeronDirectoryName(dirB.toString()));
             Subscription subscription = b.addSubscription(
                 "aeron:udp?endpoint=127.0.0.1:40456", 1001);
             Publication publication = a.addPublication(
                 "aeron:udp?endpoint=127.0.0.1:40456", 1001)) {
            long deadline = System.nanoTime() + 10_000_000_000L;
            while ((!publication.isConnected() || subscription.imageCount() == 0)
                && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(publication.isConnected(), "UDP publication not connected");
            UnsafeBuffer buffer = new UnsafeBuffer(new byte[]{1, 2, 3, 4});
            while (publication.offer(buffer, 0, 4) < 0 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            AtomicReference<byte[]> received = new AtomicReference<>();
            while (received.get() == null && System.nanoTime() < deadline) {
                subscription.poll((bytes, offset, length, header) -> {
                    byte[] copy = new byte[length];
                    bytes.getBytes(offset, copy);
                    received.set(copy);
                }, 10);
            }
            assertEquals(4, received.get().length);
        }
    }
}
