package com.quantlink.fin.venue;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import io.aeron.Aeron;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Market-data generator owned by the simulated venue.
 *
 * <p>After SimLocal was retired the external {@code SimMdPublisher} bridge was
 * left behind, so two processes wrote stream 1001 and consumers frequently
 * read a stale term. The venue is the single writer now: it publishes its own
 * quotes for the configured instruments with wall-clock timestamps.</p>
 */
final class SimVenueMarketDataGenerator implements AutoCloseable {
    private static final Logger log =
        LoggerFactory.getLogger(SimVenueMarketDataGenerator.class);

    record Instrument(String id, double basePrice, double tickSize, String exchange) {
    }

    static final List<Instrument> DEFAULT_INSTRUMENTS = List.of(
        new Instrument("ag2612", 11_800.0, 1.0, "SHFE"),
        new Instrument("ag2706", 11_850.0, 1.0, "SHFE"),
        new Instrument("au2612", 875.0, 0.02, "SHFE"),
        new Instrument("au2612C920", 1.80, 0.01, "SHFE"),
        new Instrument("au2612P900", 6.80, 0.01, "SHFE")
    );

    private final Aeron aeron;
    private final String channel;
    private final int stream;
    private final String venueId;
    private final String environment;
    private final long sourceSessionId;
    private final long publicationEpoch;
    private final Map<String, java.util.concurrent.atomic.AtomicLong> seqByInstrument =
        new ConcurrentHashMap<>();
    private MarketDataPublisher publisher;
    private int publishFailures;
    private final List<Instrument> instruments;
    private final ScheduledExecutorService scheduler;
    private final Map<String, Double> lastPrices = new ConcurrentHashMap<>();
    private final Random random = new Random(42);

    SimVenueMarketDataGenerator(Aeron aeron, String channel, int stream,
                                List<Instrument> instruments,
                                String venueId, String environment) {
        this.aeron = aeron;
        this.channel = channel;
        this.stream = stream;
        this.venueId = venueId;
        this.environment = environment;
        this.sourceSessionId = 1;
        this.publicationEpoch = Math.max(1, System.currentTimeMillis() * 1_000_000L);
        this.publisher = new MarketDataPublisher(aeron, channel, stream);
        this.instruments = List.copyOf(instruments);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "sim-venue-md");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleAtFixedRate(this::publish, 0, 100, TimeUnit.MILLISECONDS);
    }

    private void publish() {
        long now = System.currentTimeMillis() * 1_000_000L;
        for (Instrument instrument : instruments) {
            double previous = lastPrices.getOrDefault(instrument.id(), instrument.basePrice());
            double last = previous + random.nextGaussian() * instrument.basePrice() * 0.00005;
            lastPrices.put(instrument.id(), last);

            double tick = instrument.tickSize();
            double bid = Math.round((last - tick) / tick) * tick;
            double ask = Math.round((last + tick) / tick) * tick;
            double[] bidPrices = new double[5];
            int[] bidQtys = new int[5];
            double[] askPrices = new double[5];
            int[] askQtys = new int[5];
            for (int level = 0; level < 5; level++) {
                bidPrices[level] = round(bid - tick * level, tick);
                askPrices[level] = round(ask + tick * level, tick);
                bidQtys[level] = 5 + random.nextInt(20);
                askQtys[level] = 5 + random.nextInt(20);
            }
            long seq = seqByInstrument
                .computeIfAbsent(instrument.id(),
                    ignored -> new java.util.concurrent.atomic.AtomicLong())
                .incrementAndGet();
            long result = publisher.publishV2(new MarketDataMessage(
                instrument.id(), now, last, 0, 0,
                bidPrices, bidQtys, askPrices, askQtys, true),
                venueId, instrument.exchange(), sourceSessionId, publicationEpoch,
                seq, now, environment);
            publishFailures = result >= 0 ? 0 : publishFailures + 1;
        }
        // Aeron occasionally leaves an IPC publication in a closed state after
        // a driver/subscriber churn; recreate it instead of publishing into the
        // void forever.
        if (publishFailures > 100) {
            log.warn("[sim-venue-md] reset publication after {} failures: last={} {}",
                publishFailures, publisher.lastResult(), publisher.diagnostics(), QuantLinkLog.event("fin.venue.market_data.sim_venue_market_data_generator"));
            publishFailures = 0;
            try {
                publisher.close();
            } catch (RuntimeException ignored) {
                // already closed
            }
            publisher = new MarketDataPublisher(aeron, channel, stream);
        }
    }

    private static double round(double price, double tick) {
        return Math.round(price / tick) * tick;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        publisher.close();
    }
}
