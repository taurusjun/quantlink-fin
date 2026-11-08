package com.quantlink.fin.sim;

import io.aeron.Aeron;

import java.nio.file.Path;

/**
 * Standalone SimLocal matching-engine gateway.
 *
 * <p>It consumes market data and order requests from Aeron and publishes
 * order updates/trades on the SimLocal ORS streams. The control plane only
 * mirrors these events asynchronously; it is not in the execution path.
 */
public final class SimExchangeAeronMain {
    private SimExchangeAeronMain() {
    }

    public static void main(String[] args) throws Exception {
        String aeronDir = "";
        int orderStream = 2120;
        int cancelStream = 2121;
        int updateStream = 2122;
        int tradeStream = 2123;
        double cash = 10_000_000;
        String snapshotFile = "";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--order-stream" -> orderStream = Integer.parseInt(args[++i]);
                case "--cancel-stream" -> cancelStream = Integer.parseInt(args[++i]);
                case "--update-stream" -> updateStream = Integer.parseInt(args[++i]);
                case "--trade-stream" -> tradeStream = Integer.parseInt(args[++i]);
                case "--cash" -> cash = Double.parseDouble(args[++i]);
                case "--snapshot-file" -> snapshotFile = args[++i];
                default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
            }
        }
        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) {
            context.aeronDirectoryName(aeronDir);
        }
        try (Aeron aeron = Aeron.connect(context);
             SimExchangeAeronGateway gateway = new SimExchangeAeronGateway(
                 aeron, new SimExchange(cash, 0.0001), orderStream, cancelStream,
                 updateStream, tradeStream,
                 snapshotFile.isBlank() ? null : Path.of(snapshotFile))) {
            System.out.println("[sim-exchange] order=" + orderStream
                + " cancel=" + cancelStream + " update=" + updateStream
                + " trade=" + tradeStream);
            while (!Thread.currentThread().isInterrupted()) {
                gateway.poll(100);
            }
        }
    }
}
