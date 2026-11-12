package com.quantlink.fin.control.aeron;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AeronWorkerTest {
    @Test
    void stopsAnInterruptibleWorker() {
        Thread worker = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }, "test-worker");
        worker.start();
        assertTrue(AeronWorker.stop(worker, 2_000));
        assertFalse(worker.isAlive());
    }

    @Test
    void reportsTimeoutWhenWorkerIgnoresInterrupt() throws Exception {
        Thread stubborn = new Thread(() -> {
            long end = System.currentTimeMillis() + 300;
            while (System.currentTimeMillis() < end) Thread.onSpinWait();
        }, "stubborn-worker");
        stubborn.setDaemon(true);
        stubborn.start();
        assertFalse(AeronWorker.stop(stubborn, 20));
        stubborn.join(1_000);
    }

    @Test
    void timeoutWithLoggerStillReturnsFalse() throws Exception {
        Thread stubborn = new Thread(() -> {
            long end = System.currentTimeMillis() + 300;
            while (System.currentTimeMillis() < end) Thread.onSpinWait();
        }, "stubborn-logged-worker");
        stubborn.setDaemon(true);
        stubborn.start();
        assertFalse(AeronWorker.stop(stubborn, 20,
            org.slf4j.LoggerFactory.getLogger(AeronWorkerTest.class), "test-worker"));
        stubborn.join(1_000);
    }
}
