package com.quantlink.fin.runner.centre;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import io.aeron.Aeron;

/**
 * One end of the centre stream's connection to its media driver, opened on first use
 * and reopened after the driver went away. Neither end may die with the driver: the
 * centre service keeps computing and saving its centre, the readers keep their last
 * frame and judge it by its age (docs/architecture/33 §4.3).
 */
abstract class CentreLink implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(CentreLink.class);

    /** Waits this long for a driver at connect; the caller's thread is the one that waits. */
    private static final long DRIVER_TIMEOUT_MS = 2_000;
    private static final long RETRY_MS = 5_000;

    private final String aeronDir;
    private final String name;
    private Aeron aeron;
    private volatile boolean broken;
    private long nextTry;
    private boolean warned;

    CentreLink(String aeronDir, String name) {
        this.aeronDir = aeronDir == null ? "" : aeronDir;
        this.name = name;
    }

    /** Opens this end's publication or subscription on a fresh client. */
    abstract void open(Aeron aeron);

    /** Drops this end's publication or subscription; the client closes after it. */
    abstract void drop();

    /** @return true when connected, connecting now if due; never throws */
    final boolean connected() {
        if (broken) reset();
        if (aeron != null) return true;
        long now = System.currentTimeMillis();
        if (now < nextTry) return false;
        nextTry = now + RETRY_MS;
        try {
            Aeron.Context context = new Aeron.Context()
                .driverTimeoutMs(DRIVER_TIMEOUT_MS)
                .errorHandler(error -> broken = true);
            if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
            aeron = Aeron.connect(context);
            open(aeron);
            if (warned) log.info("[centre] {} connected to the media driver again", name, QuantLinkLog.event("fin.runner.transport.centre_link"));
            warned = false;
            return true;
        } catch (RuntimeException ex) {
            if (!warned) {
                log.warn("[centre] {}: no media driver in {} ({}); retrying every {} s", name, (aeronDir.isBlank() ? "the default Aeron dir" : aeronDir), ex.getMessage(), RETRY_MS / 1000, QuantLinkLog.event("fin.runner.transport.centre_link"));
                warned = true;
            }
            reset();
            return false;
        }
    }

    /** A failed operation on this end: reconnect on the next use. */
    final void fail() {
        broken = true;
    }

    private void reset() {
        broken = false;
        try {
            drop();
        } catch (RuntimeException ignored) {
            // the driver is gone; nothing to release on its side
        }
        if (aeron != null) {
            try {
                aeron.close();
            } catch (RuntimeException ignored) {
                // as above
            }
        }
        aeron = null;
    }

    @Override
    public final void close() {
        reset();
    }
}
