package com.quantlink.fin.aeron;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AeronEchoTest {
    @Test
    void javaIpcEchoTenThousandMessages() throws Exception {
        int count = 10_000;
        try (AeronEcho echo = new AeronEcho()) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread server = new Thread(() -> {
                try {
                    echo.runServer(count);
                } catch (Throwable t) {
                    failure.set(t);
                }
            }, "aeron-echo-server");
            server.start();

            long[] latencies = echo.runClient(count);
            server.join(Duration.ofSeconds(20).toMillis());

            assertFalse(server.isAlive(), "server did not finish");
            if (failure.get() != null) {
                throw new AssertionError("server failed", failure.get());
            }
            assertTrue(AeronEcho.p50(latencies) > 0);
            assertTrue(AeronEcho.p99(latencies) >= AeronEcho.p50(latencies));

            System.out.printf("Aeron IPC Java echo: count=%d p50=%dns p99=%dns%n",
                count, AeronEcho.p50(latencies), AeronEcho.p99(latencies));
        }
    }
}
