package com.quantlink.fin.sim;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
    private static final DeployEnvironment DEPLOY_ENVIRONMENT = validateStartupEnvironment();
    private static final Logger log = LoggerFactory.getLogger(SimExchangeAeronMain.class);

    private SimExchangeAeronMain() {
    }

    private static DeployEnvironment validateStartupEnvironment() {
        DeployEnvironment environment = DeployEnvironment.current();
        environment.validateLogDir(System.getenv("LOG_DIR"));
        return environment;
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("sim-exchange");
        DeployEnvironment deployEnvironment = DEPLOY_ENVIRONMENT;
        String aeronDir = "";
        int orderStream = 2120;
        int cancelStream = 2121;
        int updateStream = 2122;
        int tradeStream = 2123;
        double cash = 10_000_000;
        String snapshotFile = "";
        String boundAccount = "";
        String boundAgentId = "";
        long expectedFencingToken = 0;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--order-stream" -> orderStream = Integer.parseInt(args[++i]);
                case "--cancel-stream" -> cancelStream = Integer.parseInt(args[++i]);
                case "--update-stream" -> updateStream = Integer.parseInt(args[++i]);
                case "--trade-stream" -> tradeStream = Integer.parseInt(args[++i]);
                case "--cash" -> cash = Double.parseDouble(args[++i]);
                case "--snapshot-file" -> snapshotFile = args[++i];
                case "--account" -> boundAccount = args[++i];
                case "--agent-id" -> boundAgentId = args[++i];
                case "--fencing-token" -> expectedFencingToken = Long.parseLong(args[++i]);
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
                 updateStream, tradeStream, snapshot, boundAccount,
                 boundAgentId, expectedFencingToken)) {
            log.info("[sim-exchange] order={} cancel={} update={} trade={}", orderStream, cancelStream, updateStream, tradeStream, QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_main"));
            while (!Thread.currentThread().isInterrupted()) {
                gateway.poll(100);
            }
        }
    }

    private static void seed(SimExchange exchange, Path snapshot) {
        if (snapshot == null || !Files.isRegularFile(snapshot)) return;
        try {
            String json = Files.readString(snapshot);
            Matcher cash = Pattern.compile("\"cash\":([-0-9.eE]+)").matcher(json);
            Matcher fees = Pattern.compile("\"fees\":([-0-9.eE]+)").matcher(json);
            if (cash.find() && fees.find()) {
                exchange.seedAccount(Double.parseDouble(cash.group(1)),
                    Double.parseDouble(fees.group(1)));
            }
            Matcher positions = Pattern.compile(
                "\\{\"instrumentId\":\"([^\"]*)\",\"netQty\":(-?\\d+),"
                    + "\"avgPrice\":([-0-9.eE]+)(?:,\"realisedPnl\":([-0-9.eE]+))?"
                    + "(?:,\"todayLong\":(-?\\d+))?(?:,\"todayShort\":(-?\\d+))?"
                    + "(?:,\"yesterdayLong\":(-?\\d+))?(?:,\"yesterdayShort\":(-?\\d+))?\\}")
                .matcher(json);
            while (positions.find()) {
                int net = Integer.parseInt(positions.group(2));
                exchange.seedPosition(positions.group(1), net,
                    Double.parseDouble(positions.group(3)),
                    positions.group(4) == null ? 0 : Double.parseDouble(positions.group(4)),
                    positions.group(5) == null ? Math.max(0, net)
                        : Integer.parseInt(positions.group(5)),
                    positions.group(6) == null ? Math.max(0, -net)
                        : Integer.parseInt(positions.group(6)),
                    positions.group(7) == null ? 0 : Integer.parseInt(positions.group(7)),
                    positions.group(8) == null ? 0 : Integer.parseInt(positions.group(8)));
            }
            Matcher orders = Pattern.compile("\\{[^{}]*\"clientOrderId\"[^{}]*\\}")
                .matcher(json);
            while (orders.find()) {
                String row = orders.group();
                long clientOrderId = longField(row, "clientOrderId");
                String instrument = textField(row, "instrumentId");
                String side = textField(row, "side");
                double price = doubleField(row, "price");
                int qty = (int) longField(row, "qty");
                int remaining = (int) longField(row, "remaining");
                int filled = (int) longField(row, "filled");
                String account = textField(row, "accountId");
                String offset = textField(row, "offset");
                String tif = textField(row, "timeInForce");
                String strategyKey = textField(row, "strategyKey");
                String requestId = textField(row, "requestId");
                boolean market = row.contains("\"market\":true");
                SimOrderRequest request = new SimOrderRequest(
                    clientOrderId, instrument,
                    "B".equalsIgnoreCase(side) ? SimSide.BUY : SimSide.SELL,
                    price, qty, market,
                    tif.isBlank() ? SimTimeInForce.DAY : SimTimeInForce.valueOf(tif),
                    requestId, strategyKey, account,
                    offset.isBlank() ? "OPEN" : offset);
                exchange.seedOrder(request, remaining, filled, filled * price);
            }
            log.info("[sim-exchange] seeded account/orders/positions from {}", snapshot, QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_main"));
        } catch (Exception ex) {
            log.error("[sim-exchange] snapshot seed failed", QuantLinkLog.event("fin.sim.transport.sim_exchange_aeron_main"), ex);
        }
    }

    private static long longField(String row, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\":(-?\\d+)").matcher(row);
        return matcher.find() ? Long.parseLong(matcher.group(1)) : 0;
    }

    private static double doubleField(String row, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\":([-0-9.eE]+)").matcher(row);
        return matcher.find() ? Double.parseDouble(matcher.group(1)) : 0;
    }

    private static String textField(String row, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\":\"([^\"]*)\"").matcher(row);
        return matcher.find() ? matcher.group(1) : "";
    }
}
