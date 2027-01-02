package com.quantlink.fin.control.aeron;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;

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

    /**
     * Stop a consumer worker and only allow the caller to close native
     * resources when the worker has actually exited. A join timeout means the
     * worker may still be inside a native poll; closing its subscription at
     * that point can reproduce the SIGSEGV this helper exists to prevent.
     */
    static boolean stop(Thread worker, long timeoutMs, Logger log, String component) {
        if (stop(worker, timeoutMs)) return true;
        log.warn("[{}] worker did not stop in {}ms; keeping Aeron resources open",
            component, timeoutMs, QuantLinkLog.event("fin.control.transport.aeron_worker"));
        return false;
    }
}
