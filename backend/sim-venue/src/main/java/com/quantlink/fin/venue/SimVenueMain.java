package com.quantlink.fin.venue;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.QuantLinkLog;

import com.quantlink.logging.LoggingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.runtime.process.StopRequest;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;
import com.quantlink.fin.sim.SimExchange;
import io.aeron.Aeron;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Standalone simulated venue.
 *
 * <p>It exposes the same Aeron/SBE execution and market-data contract as the
 * CTP adapter. The trading host does not call Java objects in this process.
 *
 * <p>Quotes: by default the venue makes its own and publishes them on the market-data
 * stream. With {@code --quotes quote-service} it logs in to the quote service itself
 * ({@code QF_MD_URL}, {@code QF_MD_USER}, {@code QF_MD_PWD}; the contracts of each
 * {@code --underlying} from the quote cache at {@code QF_REDIS_HOST}) and matches against
 * those real quotes; it publishes no quotes then. {@code --match cross} fills an order in
 * full at its own price once it reaches the opposite best price, the vol_reversion
 * replay's rule (docs/runbooks/volrev-paper-pc117.md).</p>
 */
public final class SimVenueMain {
    private static final DeployEnvironment DEPLOY_ENVIRONMENT = validateStartupEnvironment();
    private static final Logger log = LoggerFactory.getLogger(SimVenueMain.class);

    private SimVenueMain() {
    }

    private static DeployEnvironment validateStartupEnvironment() {
        DeployEnvironment environment = DeployEnvironment.current();
        environment.validateLogDir(System.getenv("LOG_DIR"));
        return environment;
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("sim-venue");
        DeployEnvironment deployEnvironment = DEPLOY_ENVIRONMENT;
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
        List<SimVenueMarketDataGenerator.Instrument> mdInstruments =
            new ArrayList<>(SimVenueMarketDataGenerator.DEFAULT_INSTRUMENTS);
        boolean customInstruments = false;
        Path snapshot = Path.of("state/sim-venue-snapshot.json");
        Path journal = Path.of("state/sim-venue-journal.jsonl");
        Path health = Path.of("state/sim-venue-health.json");
        String quotes = "generated";
        List<String> underlyings = new ArrayList<>();
        SimExchange.MatchRule matchRule = SimExchange.MatchRule.DEPTH;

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
                case "--quotes" -> quotes = args[++i];
                case "--underlying" -> underlyings.add(args[++i]);
                case "--match" -> matchRule = SimExchange.MatchRule.valueOf(args[++i].toUpperCase(Locale.ROOT));
                default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
            }
        }

        boolean quoteService = switch (quotes) {
            case "generated" -> false;
            case "quote-service" -> true;
            default -> throw new IllegalArgumentException("--quotes is generated or quote-service, not " + quotes);
        };
        if (quoteService && underlyings.isEmpty()) {
            throw new IllegalArgumentException("--quotes quote-service needs at least one --underlying");
        }
        // Windows: the session task cannot signal a console process; it leaves this file instead
        String stopFile = System.getenv("QF_STOP_FILE");
        if (stopFile != null && !stopFile.isBlank()) StopRequest.watch(Path.of(stopFile), "sim-venue");

        VenueStore store = new VenueStore(snapshot, journal);
        VenueSnapshot recovered = store.load();
        SimExchange exchange = new SimExchange(cash, feeRate, matchRule);
        VenueStore.restore(exchange, recovered);

        SimVenueGateway.Config config = new SimVenueGateway.Config(
            venueId, accountId, agentId, fencingToken,
            orderChannel, orderStream, cancelChannel, cancelStream,
            updateChannel, updateStream, tradeChannel, tradeStream,
            mdChannel, quoteService ? 0 : mdStream, positionStream, accountStream, sessionStream,
            snapshot, journal, health);

        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        try (Aeron aeron = Aeron.connect(context);
             SimVenueGateway gateway = new SimVenueGateway(aeron, exchange, store, config);
             SimVenueMarketDataGenerator marketData = quoteService ? null
                 : new SimVenueMarketDataGenerator(aeron, mdChannel, mdStream, mdInstruments, venueId, "SHADOW");
             QuoteCenterFeed feed = quoteService ? LiveQuotes.subscribe(gateway, underlyings) : null) {
            String quoteSource = quoteService
                ? " quotes=quote-service " + underlyings
                : " mdInstruments=" + mdInstruments.size();
            log.info("[sim-venue] id={} account={} order={}:{} update={}:{} md={}:{} position={} account={}{} match={} recovered={}", venueId, accountId, orderChannel, orderStream, updateChannel, updateStream, mdChannel, mdStream, positionStream, accountStream, quoteSource, matchRule, (recovered != null ? recovered.sequence() : 0), QuantLinkLog.event("fin.venue.system.sim_venue_main"));
            while (!Thread.currentThread().isInterrupted()) {
                if (aeron.isClosed()) {
                    // the media driver stopped or timed this client out (a long pause of the
                    // process): no order arrives any more. Every event is already in the journal;
                    // the session task starts the venue again and it recovers from there
                    log.error("[sim-venue] the Aeron client is closed (the media driver stopped or timed it out): exiting", QuantLinkLog.event("fin.venue.system.sim_venue_main"));
                    System.exit(1);
                }
                gateway.poll(100);
                if (!gateway.isConnected()) {
                    Thread.sleep(5);
                }
            }
        }
    }
}
