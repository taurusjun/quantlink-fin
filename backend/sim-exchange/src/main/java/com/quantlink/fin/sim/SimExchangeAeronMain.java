package com.quantlink.fin.sim;

import io.aeron.Aeron;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        Path snapshot = snapshotFile.isBlank() ? null : Path.of(snapshotFile);
        SimExchange exchange = new SimExchange(cash, 0.0001);
        seed(exchange, snapshot);
        try (Aeron aeron = Aeron.connect(context);
             SimExchangeAeronGateway gateway = new SimExchangeAeronGateway(
                 aeron, exchange, orderStream, cancelStream,
                 updateStream, tradeStream, snapshot)) {
            System.out.println("[sim-exchange] order=" + orderStream
                + " cancel=" + cancelStream + " update=" + updateStream
                + " trade=" + tradeStream);
            while (!Thread.currentThread().isInterrupted()) {
                gateway.poll(100);
            }
        }
    }

    private static void seed(SimExchange exchange, Path snapshot) {
        if (snapshot == null || !Files.isRegularFile(snapshot)) return;
        try {
            String json = Files.readString(snapshot);
            Matcher positions = Pattern.compile(
                "\\{\"instrumentId\":\"([^\"]*)\",\"netQty\":(-?\\d+),\"avgPrice\":([-0-9.eE]+)\\}")
                .matcher(json);
            while (positions.find()) {
                exchange.seedPosition(positions.group(1),
                    Integer.parseInt(positions.group(2)),
                    Double.parseDouble(positions.group(3)));
            }
            Matcher orders = Pattern.compile(
                "\\{\"clientOrderId\":(\\d+),\"instrumentId\":\"([^\"]*)\",\"side\":\"([BS])\","
                    + "\"price\":([-0-9.eE]+),\"qty\":(\\d+),\"remaining\":(\\d+),\"strategyKey\":\"([^\"]*)\"\\}")
                .matcher(json);
            while (orders.find()) {
                long id = Long.parseLong(orders.group(1));
                exchange.seedOrder(new SimOrderRequest(id, orders.group(2),
                    "B".equals(orders.group(3)) ? SimSide.BUY : SimSide.SELL,
                    Double.parseDouble(orders.group(4)), Integer.parseInt(orders.group(5)),
                    false, SimTimeInForce.DAY, "", orders.group(7)),
                    Integer.parseInt(orders.group(6)));
            }
            System.out.println("[sim-exchange] seeded positions/orders from " + snapshot);
        } catch (Exception ex) {
            System.err.println("[sim-exchange] snapshot seed failed: " + ex.getMessage());
        }
    }
}
