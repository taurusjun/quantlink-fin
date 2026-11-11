package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import io.aeron.Aeron;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses qf-sim-long stdout and publishes 5-level SimVenue market data to
 * Aeron, so runners can consume it without going through the control plane.
 *
 * <p>The publication keeps a small term buffer: with the default 16MB term a
 * late subscriber starts minutes behind the live tail and every freshness check
 * (runner maxTickAgeMillis, indicator TTL) sees stale timestamps even though
 * the feed is running.</p>
 */
public final class SimMdPublisher {
    private static final Pattern TICK = Pattern.compile(
        "\\[(?:ctp|sim)\\] tick (?<instrument>\\S+) last=(?<last>[0-9.]+) "
            + "bid=(?<bid>[0-9.]+) ask=(?<ask>[0-9.]+) "
            + "bidQty=(?<bidQty>-?[0-9]+) askQty=(?<askQty>-?[0-9]+) volume=(?<volume>-?[0-9]+)");

    private SimMdPublisher() {
    }

    public static void main(String[] args) throws Exception {
        String aeronDir = "";
        for (int i = 0; i < args.length; i++) {
            if ("--aeron-dir".equals(args[i]) && i + 1 < args.length) {
                aeronDir = args[++i];
            }
        }
        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        try (Aeron aeron = Aeron.connect(context);
             MarketDataPublisher publisher = new MarketDataPublisher(
                 aeron, AeronStreams.CHANNEL + "?term-length=65536", AeronStreams.MARKET_DATA);
             BufferedReader reader = new BufferedReader(
                 new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "sim-md-synthetic");
                t.setDaemon(true);
                return t;
            });
            scheduler.scheduleAtFixedRate(() -> synthetic(publisher), 0, 100, TimeUnit.MILLISECONDS);
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = TICK.matcher(line);
                if (!matcher.find()) continue;
                String instrument = matcher.group("instrument");
                double bid = Double.parseDouble(matcher.group("bid"));
                double ask = Double.parseDouble(matcher.group("ask"));
                double tick = instrument.startsWith("au") ? 0.02 : 1.0;
                int bidQty = Math.max(0, Integer.parseInt(matcher.group("bidQty")));
                int askQty = Math.max(0, Integer.parseInt(matcher.group("askQty")));
                double[] bidPrices = new double[5];
                int[] bidQtys = new int[5];
                double[] askPrices = new double[5];
                int[] askQtys = new int[5];
                for (int level = 0; level < 5; level++) {
                    bidPrices[level] = Math.round((bid - level * tick) / tick) * tick;
                    askPrices[level] = Math.round((ask + level * tick) / tick) * tick;
                    bidQtys[level] = Math.max(1, bidQty + level);
                    askQtys[level] = Math.max(1, askQty + level);
                }
                publish(publisher, new MarketDataMessage(
                    instrument,
                    System.currentTimeMillis() * 1_000_000L,
                    Double.parseDouble(matcher.group("last")),
                    Long.parseLong(matcher.group("volume")),
                    0,
                    bidPrices, bidQtys, askPrices, askQtys, true
                ));
            }
            scheduler.shutdownNow();
        }
    }

    private static final Random RANDOM = new Random(42);
    private static final double[][] BASES = {
        {11800.0, 1.0}, {11850.0, 1.0}, {1.80, 0.01}, {6.80, 0.01}
    };
    private static final String[] SYNTHETIC = {
        "ag2612", "ag2706", "au2612C920", "au2612P900"
    };

    private static synchronized void synthetic(MarketDataPublisher publisher) {
        for (int index = 0; index < SYNTHETIC.length; index++) {
            double tick = BASES[index][1];
            double base = BASES[index][0];
            double last = base + RANDOM.nextGaussian() * base * 0.00005;
            double bid = Math.round((last - tick) / tick) * tick;
            double ask = Math.round((last + tick) / tick) * tick;
            double[] bidPrices = new double[5];
            int[] bidQtys = new int[5];
            double[] askPrices = new double[5];
            int[] askQtys = new int[5];
            for (int level = 0; level < 5; level++) {
                bidPrices[level] = Math.round((bid - tick * level) / tick) * tick;
                askPrices[level] = Math.round((ask + tick * level) / tick) * tick;
                bidQtys[level] = 5 + RANDOM.nextInt(20);
                askQtys[level] = 5 + RANDOM.nextInt(20);
            }
            publish(publisher, new MarketDataMessage(SYNTHETIC[index],
                System.currentTimeMillis() * 1_000_000L,
                last, 0, 0, bidPrices, bidQtys, askPrices, askQtys, true));
        }
    }

    private static synchronized void publish(MarketDataPublisher publisher,
                                             MarketDataMessage message) {
        publisher.publish(message);
    }
}
