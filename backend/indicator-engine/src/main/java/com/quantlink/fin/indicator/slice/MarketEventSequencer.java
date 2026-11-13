package com.quantlink.fin.indicator.slice;

import java.util.HashMap;
import java.util.Map;

/**
 * D2/D4 boundary guard for live market events. Sequence is scoped by
 * venue+instrument+session so two instruments or a new session cannot collide.
 */
public final class MarketEventSequencer {
    public enum Decision { ACCEPT, DUPLICATE_OR_STALE, GAP }

    private record Key(String venue, String instrument, int sessionId) {
    }

    private record Cursor(long seq, long eventAsOf) {
    }

    private final long maxGap;
    private final Map<Key, Cursor> cursors = new HashMap<>();

    public MarketEventSequencer(long maxGap) {
        if (maxGap < 0) throw new IllegalArgumentException("maxGap must be >= 0");
        this.maxGap = maxGap;
    }

    public synchronized Decision observe(MarketEvent event) {
        // sessionId is the Aeron publication session, not a monotonic CTP
        // source session. A CTP reconnect may produce a lower/random session
        // id; rejecting it would freeze the live engine forever.
        Key key = new Key(event.counterpartyId(), event.instrumentId(), event.sessionId());
        Cursor previous = cursors.get(key);
        if (previous != null) {
            if (event.seq() <= previous.seq()) {
                // A publisher restart can reuse the same Aeron session while
                // resetting its sequence. A newer event time wins over a lower
                // sequence number; only genuinely older data is stale.
                if (event.eventTimeMillis() <= previous.eventAsOf()) {
                    return Decision.DUPLICATE_OR_STALE;
                }
                cursors.put(key, new Cursor(event.seq(), event.eventTimeMillis()));
                return Decision.ACCEPT;
            }
            if (event.seq() - previous.seq() - 1 > maxGap) {
                cursors.put(key, new Cursor(event.seq(), event.eventTimeMillis()));
                return Decision.GAP;
            }
        }
        cursors.put(key, new Cursor(event.seq(), event.eventTimeMillis()));
        return Decision.ACCEPT;
    }

    public synchronized long lastSeq(String venue, String instrument, int sessionId) {
        Cursor cursor = cursors.get(new Key(venue, instrument, sessionId));
        return cursor == null ? 0 : cursor.seq();
    }
}
