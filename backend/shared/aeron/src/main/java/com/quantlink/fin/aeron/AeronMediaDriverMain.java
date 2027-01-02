package com.quantlink.fin.aeron;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Standalone Aeron media driver, so SimVenue, the control plane and a runner
 * can share one IPC directory without a systemd unit.
 *
 * <p>Usage: {@code --aeron-dir <dir>} or {@code -Dqf.aeron.dir=<dir>}. The driver deletes
 * nothing on shutdown: consumers decide when the directory is discarded.</p>
 */
public final class AeronMediaDriverMain {
    private static final Logger log = LoggerFactory.getLogger(AeronMediaDriverMain.class);

    private AeronMediaDriverMain() {
    }

    /**
     * A media driver inside the calling process, for a host that runs no driver of
     * its own (the option-panel host pc117: its centre service carries the driver the
     * display panel reads through). One thread for all its duties: a frame a minute
     * per chain needs nothing more. Closing the returned handle stops it.
     */
    public static AutoCloseable embedded(String aeronDir) {
        if (aeronDir == null || aeronDir.isBlank()) {
            throw new IllegalArgumentException("an embedded media driver needs an explicit directory");
        }
        MediaDriver driver = MediaDriver.launch(new MediaDriver.Context()
            .aeronDirectoryName(aeronDir)
            .threadingMode(ThreadingMode.SHARED)
            .dirDeleteOnStart(true)
            .dirDeleteOnShutdown(true));
        log.info("[aeron-driver] embedded dir={}", driver.aeronDirectoryName(), QuantLinkLog.event("fin.aeron.transport.aeron_media_driver_main"));
        return driver;
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("aeron-driver");
        // Gradle passes the directory as a system property; a shell launch uses --aeron-dir.
        String aeronDir = System.getProperty("qf.aeron.dir", "");
        for (int i = 0; i < args.length; i++) {
            if ("--aeron-dir".equals(args[i]) && i + 1 < args.length) {
                aeronDir = args[++i];
            } else {
                throw new IllegalArgumentException("unknown argument: " + args[i]);
            }
        }
        if (aeronDir.isBlank()) {
            throw new IllegalArgumentException("usage: aeron-media-driver --aeron-dir <dir>");
        }
        MediaDriver.Context context = new MediaDriver.Context()
            .aeronDirectoryName(aeronDir)
            .threadingMode(ThreadingMode.DEDICATED)
            .termBufferSparseFile(false)
            .dirDeleteOnStart(false)
            .dirDeleteOnShutdown(false);
        try (MediaDriver driver = MediaDriver.launch(context)) {
            log.info("[aeron-driver] dir={} pid={}", driver.aeronDirectoryName(), ProcessHandle.current().pid(), QuantLinkLog.event("fin.aeron.transport.aeron_media_driver_main"));
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(1_000);
            }
        }
    }
}
