package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import org.agrona.concurrent.BusySpinIdleStrategy;

public final class AeronHarness implements AutoCloseable {
    private final MediaDriver driver;
    private final Aeron aeron;

    public AeronHarness() {
        this.driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
            .dirDeleteOnStart(true)
                .dirDeleteOnShutdown(true)
            .threadingMode(ThreadingMode.DEDICATED));
        this.aeron = Aeron.connect(new Aeron.Context()
            .aeronDirectoryName(driver.aeronDirectoryName())
            .idleStrategy(new BusySpinIdleStrategy()));
    }

    public Aeron aeron() {
        return aeron;
    }

    public String aeronDirectoryName() {
        return driver.aeronDirectoryName();
    }

    @Override
    public void close() {
        aeron.close();
        driver.close();
    }
}
