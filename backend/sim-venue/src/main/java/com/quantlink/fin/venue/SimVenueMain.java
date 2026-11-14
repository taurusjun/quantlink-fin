package com.quantlink.fin.venue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.sim.SimExchange;
import io.aeron.Aeron;

import java.nio.file.Path;

/**
 * Standalone simulated venue.
 *
 * <p>It exposes the same Aeron/SBE execution and market-data contract as the
 * CTP adapter. The trading host does not call Java objects in this process.
 */
public final class SimVenueMain {
    private static final Logger log = LoggerFactory.getLogger(SimVenueMain.class);

    private SimVenueMain() {
    }

    public static void main(String[] args) throws Exception {
        String aeronDir = "";
        String venueId = "SIMVENUE";
        String accountId = "SIMVENUE-001";
        String agentId = "";
        long fencingToken = 0;
        double cash = 10_000_000;
        double feeRate = 0.0001;

        String orderChannel = AeronStreams.CHANNEL;
        String cancelChannel = AeronStreams.CHANNEL;
        String updateChannel = AeronStreams.CHANNEL;
        String tradeChannel = AeronStreams.CHANNEL;
        String mdChannel = AeronStreams.CHANNEL;
        int orderStream = 3140;
        int cancelStream = 3141;
        int updateStream = 3142;
        int tradeStream = 3143;
        int mdStream = 1001;
        int positionStream = 2014;
        int accountStream = 2018;
        int sessionStream = 4120;
        java.util.List<SimVenueMarketDataGenerator.Instrument> mdInstruments =
            new java.util.ArrayList<>(SimVenueMarketDataGenerator.DEFAULT_INSTRUMENTS);
        boolean customInstruments = false;
        Path snapshot = Path.of("state/sim-venue-snapshot.json");
        Path journal = Path.of("state/sim-venue-journal.jsonl");
        Path health = Path.of("state/sim-venue-health.json");

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--venue-id" -> venueId = args[++i];
                case "--account" -> accountId = args[++i];
                case "--agent-id" -> agentId = args[++i];
                case "--fencing-token" -> fencingToken = Long.parseLong(args[++i]);
                case "--cash" -> cash = Double.parseDouble(args[++i]);
                case "--fee-rate" -> feeRate = Double.parseDouble(args[++i]);
                case "--order-channel" -> orderChannel = args[++i];
                case "--cancel-channel" -> cancelChannel = args[++i];
                case "--update-channel" -> updateChannel = args[++i];
                case "--trade-channel" -> tradeChannel = args[++i];
                case "--md-channel" -> mdChannel = args[++i];
                case "--order-stream" -> orderStream = Integer.parseInt(args[++i]);
                case "--cancel-stream" -> cancelStream = Integer.parseInt(args[++i]);
                case "--update-stream" -> updateStream = Integer.parseInt(args[++i]);
                case "--trade-stream" -> tradeStream = Integer.parseInt(args[++i]);
                case "--md-stream" -> mdStream = Integer.parseInt(args[++i]);
                case "--position-stream" -> positionStream = Integer.parseInt(args[++i]);
                case "--account-stream" -> accountStream = Integer.parseInt(args[++i]);
                case "--session-stream" -> sessionStream = Integer.parseInt(args[++i]);
                case "--md-instrument" -> {
                    String[] parts = args[++i].split(":");
                    if (parts.length < 3 || parts.length > 4) {
                        throw new IllegalArgumentException(
                            "--md-instrument expects id:basePrice:tickSize[:exchange]");
                    }
                    if (!customInstruments) {
                        mdInstruments.clear();
                        customInstruments = true;
                    }
                    mdInstruments.add(new SimVenueMarketDataGenerator.Instrument(
                        parts[0], Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                        parts.length == 4 ? parts[3] : "SHFE"));
                }
                case "--snapshot-file" -> snapshot = Path.of(args[++i]);
                case "--journal-file" -> journal = Path.of(args[++i]);
                case "--health-file" -> health = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
            }
        }

        VenueStore store = new VenueStore(snapshot, journal);
        VenueSnapshot recovered = store.load();
        SimExchange exchange = new SimExchange(cash, feeRate);
        VenueStore.restore(exchange, recovered);

        SimVenueGateway.Config config = new SimVenueGateway.Config(
            venueId, accountId, agentId, fencingToken,
            orderChannel, orderStream, cancelChannel, cancelStream,
            updateChannel, updateStream, tradeChannel, tradeStream,
            mdChannel, mdStream, positionStream, accountStream, sessionStream,
            snapshot, journal, health);

        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        try (Aeron aeron = Aeron.connect(context);
             SimVenueGateway gateway = new SimVenueGateway(aeron, exchange, store, config);
             SimVenueMarketDataGenerator marketData =
                 new SimVenueMarketDataGenerator(aeron, mdChannel, mdStream, mdInstruments,
                     venueId, "SHADOW")) {
            log.info("[sim-venue] id=" + venueId + " account=" + accountId
                + " order=" + orderChannel + ":" + orderStream
                + " update=" + updateChannel + ":" + updateStream
                + " md=" + mdChannel + ":" + mdStream
                + " position=" + positionStream
                + " account=" + accountStream
                + " mdInstruments=" + mdInstruments.size()
                + " recovered=" + (recovered != null ? recovered.sequence() : 0));
            while (!Thread.currentThread().isInterrupted()) {
                gateway.poll(100);
                if (!gateway.isConnected()) {
                    Thread.sleep(5);
                }
            }
        }
    }
}
