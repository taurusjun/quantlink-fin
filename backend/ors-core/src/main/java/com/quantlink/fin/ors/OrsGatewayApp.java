package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.sim.SimExchange;
import io.aeron.Aeron;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Standalone ORS/SIM gateway used by the control plane's CTP venue.
 * It owns an embedded Aeron media driver and a simulated matching engine.
 */
public final class OrsGatewayApp {
    public static void main(String[] args) throws Exception {
        String dir = System.getenv().getOrDefault("QF_AERON_DIR", "/opt/quantlink-fin/aeron");
        Files.createDirectories(Path.of(dir));
        MediaDriver driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
            .aeronDirectoryName(dir)
            .dirDeleteOnStart(false)
            .threadingMode(ThreadingMode.DEDICATED));
        Aeron aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(dir));

        InstrumentRegistry registry = new InstrumentRegistry();
        registry.add(new InstrumentRegistry.Instrument("au2612", "SHFE", "au",
            InstrumentRegistry.Type.FUTURE, null, 0, 0, null, 1000, 0.02, 1));
        registry.add(new InstrumentRegistry.Instrument("ag2612", "SHFE", "ag",
            InstrumentRegistry.Type.FUTURE, null, 0, 0, null, 15, 1.0, 1));
        AccountLedger ledger = new AccountLedger(1_000_000, 0.10);
        OrsCore core = new OrsCore(registry, ledger, 0.0001);
        core.registerExchange("SHFE", new SimExchangeAdapter("SHFE-SIM", new SimExchange(1_000_000, 0.0001)));
        OrsAeronGateway gateway = new OrsAeronGateway(aeron, core);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            gateway.close();
            aeron.close();
            driver.close();
        }));
        System.out.println("[ors-gateway] aeron dir=" + dir + " stream=order-request");

        long tick = 0;
        while (true) {
            long now = System.nanoTime();
            core.onMarketData(new MarketDataMessage("au2612", now, 873.86, 0, 0,
                new double[]{873.84, 0, 0, 0, 0}, new int[]{50, 0, 0, 0, 0},
                new double[]{873.88, 0, 0, 0, 0}, new int[]{50, 0, 0, 0, 0}, false));
            core.onMarketData(new MarketDataMessage("ag2612", now, 11800, 0, 0,
                new double[]{11799, 0, 0, 0, 0}, new int[]{50, 0, 0, 0, 0},
                new double[]{11801, 0, 0, 0, 0}, new int[]{50, 0, 0, 0, 0}, false));
            gateway.poll(20);
            if (++tick % 10 == 0) {
                System.out.println("[ors-gateway] ticks=" + tick + " orders=" + core.processedOrders()
                    + " positions=" + core.positions("TEST-001").size());
            }
            Thread.sleep(200);
        }
    }
}
