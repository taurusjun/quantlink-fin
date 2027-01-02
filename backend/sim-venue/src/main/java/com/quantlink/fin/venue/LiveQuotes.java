package com.quantlink.fin.venue;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;
import com.quantlink.fin.runtime.quote.QuoteCenterMessageParser;
import com.quantlink.fin.runtime.quote.QuoteContracts;
import com.quantlink.fin.runtime.quote.RedisSnapshotClient;
import com.quantlink.fin.sim.SimMarketData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Real quotes for the simulated venue: it logs in to the quote service on its own, the
 * way the panel and the strategy do, and hands every quote of the chains' contracts to
 * the gateway's polling thread. Used on a host with no CTP adapter (pc117).
 */
final class LiveQuotes {
    private static final Logger log = LoggerFactory.getLogger(LiveQuotes.class);

    private LiveQuotes() {
    }

    /**
     * Lists the contracts of {@code underlyings} in the quote cache and subscribes them. The
     * service resends each contract's current state right after the subscription; those
     * states fill the book like any later quote.
     */
    static QuoteCenterFeed subscribe(SimVenueGateway gateway, List<String> underlyings) throws IOException {
        String url = env("QF_MD_URL");
        String redisHost = env("QF_REDIS_HOST");
        if (url.isBlank() || redisHost.isBlank()) {
            throw new IllegalStateException("--quotes quote-service needs QF_MD_URL and QF_REDIS_HOST");
        }
        List<String> contracts;
        try (RedisSnapshotClient redis = new RedisSnapshotClient(redisHost,
                Integer.parseInt(envOr("QF_REDIS_PORT", "6379")), Integer.parseInt(envOr("QF_REDIS_TIMEOUT_MS", "5000")))) {
            contracts = new ArrayList<>(QuoteContracts.discover(redis, underlyings).keySet());
        }
        QuoteCenterFeed feed = new QuoteCenterFeed(url, env("QF_MD_USER"), env("QF_MD_PWD"),
            new QuoteCenterFeed.Listener() {
                @Override
                public void onSnapshot() {
                    // the resent states arrive as quotes
                }

                @Override
                public void onQuote(QuoteCenterMessageParser.Parsed message) {
                    if (message.isMarketData()) gateway.offerMarketData(book(message.instrumentId(), message.quote()));
                }
            });
        feed.start(contracts);
        log.info("[sim-venue] quotes from the quote service {}: {} contracts of {}", url, contracts.size(), underlyings, QuantLinkLog.event("fin.venue.system.live_quotes"));
        return feed;
    }

    /** One level each side; a side without lots is an empty side, never a price to fill at. */
    static SimMarketData book(String instrumentId, OptionQuote quote) {
        return new SimMarketData(instrumentId,
            new double[] {quote.hasBid() ? quote.bid() : 0}, new int[] {quote.hasBid() ? quote.bidQty() : 0},
            new double[] {quote.hasAsk() ? quote.ask() : 0}, new int[] {quote.hasAsk() ? quote.askQty() : 0});
    }

    private static String env(String key) {
        return envOr(key, "");
    }

    private static String envOr(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
