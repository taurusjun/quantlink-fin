package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.AeronVenueMarketDataPort;
import com.quantlink.fin.aeron.MarketDataEnvelope;
import io.aeron.Aeron;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Direct Aeron market-data subscription for the strategy hot path. */
final class AeronMarketData implements MarketDataProvider {
    private static final long MAX_SYNTHETIC_AGE_MS = 60_000;
    private final Aeron aeron;
    private final AeronVenueMarketDataPort venuePort;
    private final ControlPlaneMarketData fallback;
    private volatile long lastAeronTickMs;
    private volatile long lastFallbackMs;
    private final Map<String, ControlPlaneClient.Tick> latest = new ConcurrentHashMap<>();

    AeronMarketData(RunnerConfig config, ControlPlaneClient client) {
        Aeron.Context context = new Aeron.Context();
        if (!config.aeronDir().isBlank()) {
            context.aeronDirectoryName(config.aeronDir());
        }
        this.aeron = Aeron.connect(context);
        this.venuePort = new AeronVenueMarketDataPort(aeron, config.mdChannel(), config.mdStream());
        this.fallback = new ControlPlaneMarketData(client);
        String venueId = firstNonBlank(config.get("counterpartyId", ""),
            config.get("venueId", ""), "*");
        this.venuePort.subscribe(venueId, "*", this::accept);
    }

    private void accept(MarketDataEnvelope message) {
        if (isStaleSynthetic(message.eventTimeNanos(), message.synthetic(),
                System.currentTimeMillis())) {
            // Skip the retained SimVenue backlog; pick up the live tail.
            return;
        }
        double[] bidPrices = prices(message.bidPrices());
        double[] askPrices = prices(message.askPrices());
        int[] bidQtys = quantities(message.bidQtys(), bidPrices.length);
        int[] askQtys = quantities(message.askQtys(), askPrices.length);
        double bid = bidPrices[0];
        double ask = askPrices[0];
        if (bid == 0 && ask == 0) {
            // CTP's empty-level sentinel (DBL_MAX) used to reach the strategy and
            // turn every spread into ~1.79e308. A tick with no side is unusable.
            return;
        }
        ControlPlaneClient.Tick previous = latest.get(message.instrumentId());
        long timestampMs = message.eventTimeNanos() / 1_000_000L;
        if (previous != null && !shouldReplace(previous.timestampMs(), timestampMs)) {
            // Replay/out-of-order sample: keep the newer observation.
            return;
        }
        lastAeronTickMs = System.currentTimeMillis();
        latest.put(message.instrumentId(), new ControlPlaneClient.Tick(
            message.instrumentId(),
            price(message.lastPrice()),
            bid,
            ask,
            bidQtys[0],
            askQtys[0],
            timestampMs,
            "aeron",
            bidPrices, bidQtys, askPrices, askQtys
        ));
    }

    static boolean isStaleSynthetic(long timestampNanos, boolean synthetic, long nowMs) {
        if (!synthetic) return false;
        return nowMs - timestampNanos / 1_000_000L > MAX_SYNTHETIC_AGE_MS;
    }

    static boolean shouldReplace(long existingMs, long candidateMs) {
        return existingMs <= 0 || candidateMs <= 0 || candidateMs >= existingMs;
    }

    static double price(double value) {
        // 1e12 is far above any real futures/option price and far below DBL_MAX.
        return Double.isFinite(value) && value > 0 && value < 1.0e12 ? value : 0;
    }

    static double[] prices(double[] values) {
        if (values == null || values.length == 0) return new double[]{0};
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) out[i] = price(values[i]);
        return out;
    }

    static int[] quantities(int[] values, int length) {
        int[] out = new int[length];
        if (values == null) return out;
        for (int i = 0; i < Math.min(values.length, length); i++) {
            out[i] = Math.max(0, values[i]);
        }
        return out;
    }

    @Override
    public List<ControlPlaneClient.Tick> ticks() {
        long now = System.currentTimeMillis();
        if (now - lastAeronTickMs > 2_000
            && now - lastFallbackMs > 500) {
            lastFallbackMs = now;
            try {
                for (ControlPlaneClient.Tick tick : fallback.ticks()) {
                    ControlPlaneClient.Tick previous = latest.get(tick.instrumentId());
                    if (previous == null || shouldReplace(previous.timestampMs(), tick.timestampMs())) {
                        latest.put(tick.instrumentId(), tick);
                    }
                }
                lastAeronTickMs = now;
            } catch (Exception ignored) {
                // fallback is best-effort; Aeron remains the primary path
            }
        }
        return new ArrayList<>(latest.values());
    }

    @Override
    public void close() {
        venuePort.close();
        aeron.close();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return "*";
    }
}
