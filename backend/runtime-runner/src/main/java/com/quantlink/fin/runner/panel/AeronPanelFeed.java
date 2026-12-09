package com.quantlink.fin.runner.panel;

import com.quantlink.fin.aeron.AeronVenueMarketDataPort;
import com.quantlink.fin.aeron.MarketDataEnvelope;
import com.quantlink.fin.runtime.panel.OptionQuote;
import io.aeron.Aeron;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads the quote center's sibling on the same host: the CTP adapter's Aeron
 * market-data stream.
 *
 * <p>Where the quote-center feed needs a remote WebSocket, this one needs only
 * the local Aeron directory, so a host that runs its own CTP adapter — the 190
 * server does — needs no external market-data service at all. The adapter
 * publishes best bid and ask plus the first ten levels; this class turns each
 * frame into the same {@link OptionQuote} the rest of the panel works on.</p>
 *
 * <p>A frame with no side is not a quote: CTP fills an empty level with a
 * sentinel, which used to reach the strategy and turn every spread into
 * 1.79e308. Such a frame is dropped here rather than shown as a price.</p>
 */
public final class AeronPanelFeed implements AutoCloseable {
    /** Where the frames come from, for the snapshot the panel publishes. */
    public static final String SOURCE = "AERON";

    /** Receives one quote per contract, from the Aeron thread. */
    public interface Listener {
        void onQuote(String instrumentId, OptionQuote quote);
    }

    private final Aeron aeron;
    private final AeronVenueMarketDataPort port;
    private final Map<String, Long> sequences = new ConcurrentHashMap<>();

    public AeronPanelFeed(String aeronDir, String channel, int stream, String venueId,
                          Listener listener) {
        Aeron.Context context = new Aeron.Context();
        if (aeronDir != null && !aeronDir.isBlank()) {
            context.aeronDirectoryName(aeronDir);
        }
        this.aeron = Aeron.connect(context);
        this.port = new AeronVenueMarketDataPort(aeron, channel, stream);
        String venue = venueId == null || venueId.isBlank() ? "*" : venueId;
        this.port.subscribe(venue, "*", envelope -> accept(envelope, listener));
    }

    private void accept(MarketDataEnvelope message, Listener listener) {
        double bid = level(message.bidPrices(), 0);
        double ask = level(message.askPrices(), 0);
        if (bid <= 0 && ask <= 0) return;                     // no side: not a quote
        int bidQty = quantity(message.bidQtys(), 0);
        int askQty = quantity(message.askQtys(), 0);
        long sequence = sequences.merge(message.instrumentId(), 1L, Long::sum);
        // The adapter carries no trading day of its own; the exchange time is the
        // only clock it has, and it is what the panel ages rows by.
        listener.onQuote(message.instrumentId(), new OptionQuote(
            bid, bidQty, ask, askQty,
            message.lastPrice(), message.volume(), message.openInterest(),
            0, 0,
            message.eventTimeNanos() / 1_000_000L, 0, sequence));
    }

    /** The exchange time of the newest frame seen, for the panel's own clock. */
    private static double level(double[] prices, int index) {
        if (prices == null || index >= prices.length) return 0;
        double value = prices[index];
        return Double.isFinite(value) && value > 0 && value < 1e12 ? value : 0;
    }

    private static int quantity(int[] quantities, int index) {
        if (quantities == null || index >= quantities.length) return 0;
        return Math.max(0, quantities[index]);
    }

    @Override
    public void close() {
        try {
            port.close();
        } catch (Exception ignored) {
            // shutting down anyway
        }
        try {
            aeron.close();
        } catch (Exception ignored) {
            // shutting down anyway
        }
    }
}
