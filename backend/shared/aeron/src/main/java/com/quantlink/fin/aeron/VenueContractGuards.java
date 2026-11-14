package com.quantlink.fin.aeron;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small, transport-independent guards shared by venue adapters/consumers.
 * They are deliberately fail-closed and do not infer a venue from venue_type.
 */
public final class VenueContractGuards {
    private VenueContractGuards() {
    }

    public enum SequenceDecision {
        ACCEPT,
        DUPLICATE_OR_STALE,
        GAP
    }

    public record SeqKey(String venueId, long sourceSessionId, long sourcePublicationEpoch,
                         String exchange, String instrumentId) {
    }

    /** Per-(venue, session, epoch, exchange, instrument) sequence guard. */
    public static final class SequenceTracker {
        private final Map<SeqKey, Long> last = new ConcurrentHashMap<>();

        /**
         * Establish a baseline for a key after a snapshot/restart. This is the
         * only supported way to accept a first observed sequence other than 1.
         */
        public SequenceDecision baseline(SeqKey key, long seq) {
            if (seq <= 0) throw new IllegalArgumentException("seq must start at 1");
            last.put(key, seq);
            return SequenceDecision.ACCEPT;
        }

        public SequenceDecision observe(SeqKey key, long seq) {
            if (seq <= 0) throw new IllegalArgumentException("seq must start at 1");
            Long previous = last.putIfAbsent(key, seq);
            if (previous == null) {
                return seq == 1 ? SequenceDecision.ACCEPT : SequenceDecision.GAP;
            }
            synchronized (this) {
                long current = last.get(key);
                if (seq <= current) return SequenceDecision.DUPLICATE_OR_STALE;
                last.put(key, seq);
                return seq == current + 1 ? SequenceDecision.ACCEPT : SequenceDecision.GAP;
            }
        }

        public long last(SeqKey key) {
            Long value = last.get(key);
            return value == null ? 0 : value;
        }
    }

    /** Tracks the active source session/publication epoch and rejects older ones. */
    public static final class EpochGuard {
        private long session;
        private long epoch;

        public synchronized boolean accept(long sourceSessionId, long sourcePublicationEpoch) {
            if (sourceSessionId <= 0 || sourcePublicationEpoch <= 0) return false;
            if (sourceSessionId > session
                || (sourceSessionId == session && sourcePublicationEpoch > epoch)) {
                session = sourceSessionId;
                epoch = sourcePublicationEpoch;
                return true;
            }
            return false;
        }

        public synchronized long session() {
            return session;
        }

        public synchronized long epoch() {
            return epoch;
        }
    }

    /** Rejects a cancel/submit whose order epoch or fencing token is stale. */
    public static final class FencingGuard {
        private final long currentFencingToken;
        private final long currentOrderEpoch;

        public FencingGuard(long currentFencingToken, long currentOrderEpoch) {
            this.currentFencingToken = currentFencingToken;
            this.currentOrderEpoch = currentOrderEpoch;
        }

        public boolean isCurrent(long fencingToken, long orderEpoch) {
            if (currentFencingToken > 0 && fencingToken != currentFencingToken) return false;
            if (currentFencingToken == 0 && fencingToken != 0) return false;
            return orderEpoch == currentOrderEpoch;
        }

        public void require(long fencingToken, long orderEpoch) {
            if (!isCurrent(fencingToken, orderEpoch)) {
                throw new IllegalStateException("stale fencing/orderEpoch");
            }
        }
    }

    /** First requestId wins; retries are idempotent. */
    public static final class OrderDeduper {
        private final Set<String> seen = ConcurrentHashMap.newKeySet();

        public boolean firstSeen(String requestId) {
            if (requestId == null || requestId.isBlank()) {
                throw new IllegalArgumentException("requestId is required");
            }
            return seen.add(requestId);
        }
    }

    /** Scopes a shared channel/stream key by venueId; readers must not cross-attribute. */
    public static final class VenueScopedKeys {
        private final Set<String> seen = ConcurrentHashMap.newKeySet();

        public boolean firstSeen(String channel, int stream, String venueId) {
            if (venueId == null || venueId.isBlank()) {
                throw new IllegalArgumentException("venueId is required");
            }
            return seen.add(channel + "|" + stream + "|" + venueId);
        }
    }

    /** Fail-closed capability lookup; unknown venue/capability is not a default. */
    public static final class Capabilities {
        private final Map<String, Set<String>> byVenue;

        public Capabilities(Map<String, Set<String>> byVenue) {
            this.byVenue = Map.copyOf(byVenue);
        }

        public boolean supports(String venueId, String capability) {
            Set<String> capabilities = byVenue.get(venueId);
            return capabilities != null && capabilities.contains(capability);
        }

        public void require(String venueId, String capability) {
            if (!supports(venueId, capability)) {
                throw new IllegalArgumentException("unsupported venue/capability: "
                    + venueId + "/" + capability);
            }
        }
    }

    public static boolean stale(long asOfMillis, long nowMillis, long staleAfterMs) {
        return staleAfterMs <= 0 || asOfMillis <= 0 || nowMillis - asOfMillis > staleAfterMs;
    }

    public static void requireIdentity(String venueId, String accountVenueId, String requestVenueId) {
        if (venueId == null || venueId.isBlank()
            || !venueId.equals(accountVenueId)
            || !venueId.equals(requestVenueId)) {
            throw new IllegalArgumentException("venue identity mismatch");
        }
    }
}
