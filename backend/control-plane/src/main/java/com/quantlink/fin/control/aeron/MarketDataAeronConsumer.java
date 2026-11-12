package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.market.MarketDataService;
import io.aeron.Aeron;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Consumes CTP adapter 5-level market data from Aeron into MarketDataService. */
@Component
public class MarketDataAeronConsumer {
    private static final Logger log = LoggerFactory.getLogger(MarketDataAeronConsumer.class);
    private static final long MAX_SYNTHETIC_AGE_MS = 60_000;
    private final MarketDataService marketData;
    private final AeronOrderMapper mapper;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private final List<RouteSubscriber> subscribers = new ArrayList<>();
    private Thread worker;
    private volatile boolean running;

    public MarketDataAeronConsumer(MarketDataService marketData, AeronOrderMapper mapper,
                                   @Value("${qf.aeron.enabled:false}") boolean enabled,
                                   @Value("${qf.aeron.dir:}") String aeronDir) {
        this.marketData = marketData;
        this.mapper = mapper;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) return;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) {
                context.aeronDirectoryName(aeronDir);
            }
            aeron = Aeron.connect(context);
            Set<String> seen = new LinkedHashSet<>();
            subscribe(AeronStreams.CHANNEL, AeronStreams.MARKET_DATA, null, seen);
            for (Map<String, Object> row : mapper.listRoutes()) {
                subscribe(string(row.get("md_channel")),
                    integer(row.get("md_stream")), string(row.get("venue_id")), seen);
            }
            running = true;
            worker = new Thread(this::run, "qf-market-data");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void subscribe(String channel, int stream, String counterpartyId, Set<String> seen) {
        if (stream <= 0) return;
        String actual = channel == null || channel.isBlank() ? AeronStreams.CHANNEL : channel;
        String scope = counterpartyId == null || counterpartyId.isBlank() ? "" : counterpartyId;
        // One stream can feed several venues; scope the dedup key by counterparty so
        // every venue gets its own scoped copy instead of only the first subscriber.
        if (!seen.add(actual + "|" + stream + "|" + scope)) return;
        subscribers.add(new RouteSubscriber(
            new MarketDataSubscriber(aeron, actual, stream),
            scope.isBlank() ? null : scope));
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            for (RouteSubscriber route : subscribers) {
                route.subscriber().poll(message -> accept(message, route.counterpartyId()), 10);
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    static boolean staleSynthetic(long timestampNanos, boolean synthetic, long nowMs) {
        if (!synthetic) return false;
        return nowMs - timestampNanos / 1_000_000L > MAX_SYNTHETIC_AGE_MS;
    }

    private void accept(MarketDataMessage message, String counterpartyId) {
        // SimVenue replay publications retain their previous term. A subscriber
        // that joins late starts at the term head and would replay minutes of
        // history; drop that backlog and pick up the live tail. Real CTP feeds
        // are not synthetic and are never filtered here.
        if (staleSynthetic(message.timestampNanos(), message.synthetic(),
                System.currentTimeMillis())) {
            return;
        }
        double[] bidPrices = message.bidPrices();
        int[] bidQtys = message.bidQtys();
        double[] askPrices = message.askPrices();
        int[] askQtys = message.askQtys();
        if (bidPrices.length == 0 || askPrices.length == 0) return;
        MarketDataService.Tick tick = new MarketDataService.Tick(
            message.instrumentId(),
            message.lastPrice(),
            bidPrices[0],
            askPrices[0],
            bidQtys.length == 0 ? 0 : bidQtys[0],
            askQtys.length == 0 ? 0 : askQtys[0],
            message.timestampNanos() / 1_000_000L,
            "aeron",
            0.0,
            bidPrices, bidQtys, askPrices, askQtys,
            message.volume(), message.openInterest()
        );
        if (counterpartyId == null || counterpartyId.isBlank()) {
            // Unscoped streams cannot be attributed to a venue; drop rather
            // than exposing a global instrument price.
            return;
        }
        String exchange = mapper.findExchange(message.instrumentId());
        marketData.accept(tick, counterpartyId, exchange == null ? "" : exchange);
    }

    private record RouteSubscriber(MarketDataSubscriber subscriber, String counterpartyId) {
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (!AeronWorker.stop(worker, 5000, log, "market-data")) return;
        subscribers.forEach(route -> route.subscriber().close());
        if (aeron != null) aeron.close();
    }
}
