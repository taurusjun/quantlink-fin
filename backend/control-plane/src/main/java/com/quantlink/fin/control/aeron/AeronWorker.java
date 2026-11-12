package com.quantlink.fin.control.aeron;

/** Shutdown ordering shared by the Aeron consumers. */
final class AeronWorker {
    private AeronWorker() {
    }

    /**
     * A consumer must stop polling before its subscription/Aeron context is
     * closed. Closing first leaves the worker using freed native buffers and
     * can crash the JVM (observed in IndicatorStreamConsumer.onFragment).
     */
    static boolean stop(Thread worker, long timeoutMs) {
        if (worker == null) return true;
        worker.interrupt();
        try {
            worker.join(timeoutMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        return !worker.isAlive();
    }
}
