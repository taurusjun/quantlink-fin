package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.InstrumentEncoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

import java.util.Arrays;

/**
 * Minimal Aeron IPC echo harness used by P0.
 *
 * <p>Client publishes SBE Instrument messages on {@link #REQUEST_STREAM_ID};
 * server echoes the same fragment on {@link #RESPONSE_STREAM_ID}.
 */
public final class AeronEcho implements AutoCloseable {
    public static final String CHANNEL = "aeron:ipc";
    public static final int REQUEST_STREAM_ID = 1001;
    public static final int RESPONSE_STREAM_ID = 1002;

    private final MediaDriver driver;
    private final Aeron aeron;
    private final UnsafeBuffer message = new UnsafeBuffer(new byte[512]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public AeronEcho() {
        MediaDriver.Context driverContext = new MediaDriver.Context()
            .dirDeleteOnStart(true)
            .threadingMode(ThreadingMode.DEDICATED);
        this.driver = MediaDriver.launchEmbedded(driverContext);
        this.aeron = Aeron.connect(new Aeron.Context()
            .aeronDirectoryName(driver.aeronDirectoryName())
            .idleStrategy(new BusySpinIdleStrategy()));
        encodeMessage();
    }

    /**
     * Connect to an existing Aeron media driver (for Java &lt;-&gt; C++ interop).
     */
    public AeronEcho(String aeronDirectory) {
        this.driver = null;
        this.aeron = Aeron.connect(new Aeron.Context()
            .aeronDirectoryName(aeronDirectory)
            .idleStrategy(new BusySpinIdleStrategy()));
        encodeMessage();
    }

    public void runServer(int count) {
        try (Subscription subscription = aeron.addSubscription(CHANNEL, REQUEST_STREAM_ID);
             Publication publication = aeron.addPublication(CHANNEL, RESPONSE_STREAM_ID)) {
            int received = 0;
            while (received < count) {
                int fragments = subscription.poll((buffer, offset, length, header) -> {
                    long result;
                    do {
                        result = publication.offer(buffer, offset, length);
                        if (result < 0) {
                            idle.idle();
                        }
                    } while (result < 0);
                }, 10);
                if (fragments == 0) {
                    idle.idle();
                } else {
                    received += fragments;
                }
            }
        }
    }

    public long[] runClient(int count) {
        long[] latencies = new long[count];
        try (Publication publication = aeron.addPublication(CHANNEL, REQUEST_STREAM_ID);
             Subscription subscription = aeron.addSubscription(CHANNEL, RESPONSE_STREAM_ID)) {
            int received = 0;
            for (int i = 0; i < count; i++) {
                long start = System.nanoTime();
                long result;
                do {
                    result = publication.offer(message, 0, message.capacity());
                    if (result < 0) {
                        idle.idle();
                    }
                } while (result < 0);

                while (received <= i) {
                    int fragments = subscription.poll((buffer, offset, length, header) -> {
                        // Echoed payload is not decoded here; the round-trip is the metric.
                    }, 10);
                    if (fragments == 0) {
                        idle.idle();
                    } else {
                        received += fragments;
                    }
                }
                latencies[i] = System.nanoTime() - start;
            }
        }
        return latencies;
    }

    public static long p50(long[] values) {
        return percentile(values, 0.50);
    }

    public static long p99(long[] values) {
        return percentile(values, 0.99);
    }

    public static long percentile(long[] values, double p) {
        long[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        int index = (int) Math.ceil(p * copy.length) - 1;
        return copy[Math.max(0, Math.min(index, copy.length - 1))];
    }

    private void encodeMessage() {
        new InstrumentEncoder()
            .wrapAndApplyHeader(message, 0, new MessageHeaderEncoder())
            .instrumentId("au2612")
            .exchange("SHFE")
            .instrumentType(com.quantlink.fin.sbe.InstrumentType.FUTURE)
            .product("au")
            .underlyingId("au2612")
            .expiry(202612)
            .strike(0.0)
            .callPut(com.quantlink.fin.sbe.CallPut.CALL)
            .multiplier(1000)
            .tickSize(0.02)
            .lotSize(1);
    }

    @Override
    public void close() {
        aeron.close();
        if (driver != null) {
            driver.close();
        }
    }
}
