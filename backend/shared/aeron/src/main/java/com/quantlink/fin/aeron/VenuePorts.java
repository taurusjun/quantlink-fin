package com.quantlink.fin.aeron;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Consumer-side Venue Ports. C++ adapters implement the wire contract, not
 * these Java interfaces. Unknown venue/capability is fail-closed.
 */
public final class VenuePorts {
    private VenuePorts() {
    }

    public enum Capability {
        MD, ORDER, CANCEL, POSITION, ACCOUNT, CALENDAR, SETTLEMENT, FEES,
        MARGIN, OPTION_CHAIN, RECONCILIATION, HEALTH, SNAPSHOT, TRADE,
        ORDER_SNAPSHOT, TRADE_SNAPSHOT, REPLAY
    }

    public record VenueDescriptor(String venueId, Set<Capability> capabilities) {
        public VenueDescriptor {
            if (venueId == null || venueId.isBlank()) {
                throw new IllegalArgumentException("venueId is required");
            }
            capabilities = Set.copyOf(capabilities);
        }
    }

    public record OrderSubmission(String requestId, boolean acceptedForPublication) {
    }

    public record CancelSubmission(String requestId, boolean acceptedForPublication) {
    }

    public record Snapshot<T>(T value, Instant asOf, boolean stale) {
    }

    public record AccountSnapshot(String accountId, double balance, double available, Instant asOf) {
    }

    public record PositionSnapshot(String accountId, String instrumentId, long longQty,
                                   long shortQty, double avgPrice) {
    }

    public record VenueSession(String venueId, String accountId, String orsId,
                               long sourceSessionId, long publicationEpoch,
                               long fencingToken, String state, Instant asOf) {
    }

    public interface VenueRegistryPort {
        VenueDescriptor require(String venueId);

        List<VenueDescriptor> list(Capability capability);
    }

    public interface VenueMarketDataPort {
        AutoCloseable subscribe(String venueId, String instrumentId,
                                Consumer<MarketDataMessage> sink);
    }

    public interface VenueExecutionPort {
        OrderSubmission submit(String venueId, String requestId);

        CancelSubmission cancel(String venueId, String requestId);
    }

    public interface VenueAccountPort {
        Snapshot<AccountSnapshot> account(String venueId, String accountId);

        Snapshot<List<PositionSnapshot>> positions(String venueId, String accountId);
    }

    public interface VenueHealthPort {
        VenueSession session(String venueId, String accountId, String orsId);
    }

    /** Small fail-closed registry useful for tests and shadow wiring. */
    public static final class InMemoryRegistry implements VenueRegistryPort {
        private final Map<String, VenueDescriptor> byVenue;

        public InMemoryRegistry(List<VenueDescriptor> descriptors) {
            this.byVenue = descriptors.stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                    VenueDescriptor::venueId, d -> d));
        }

        @Override
        public VenueDescriptor require(String venueId) {
            VenueDescriptor descriptor = byVenue.get(venueId);
            if (descriptor == null) {
                throw new IllegalArgumentException("unknown venue: " + venueId);
            }
            return descriptor;
        }

        @Override
        public List<VenueDescriptor> list(Capability capability) {
            return byVenue.values().stream()
                .filter(d -> d.capabilities().contains(capability))
                .toList();
        }
    }
}
