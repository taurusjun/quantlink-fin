package com.quantlink.fin.aeron;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Consumer-side Venue Ports. C++ adapters implement the wire contract, not
 * these Java interfaces. Unknown venue/capability is fail-closed.
 *
 * <p>Ports are event-oriented: market data, execution updates and position
 * updates are delivered through callbacks. Snapshot methods are for bootstrap
 * and reconciliation only and must not be used as a hot-path substitute for
 * the event callbacks.</p>
 */
public final class VenuePorts {
    private VenuePorts() {
    }

    public enum Capability {
        MD, ORDER, CANCEL, POSITION, ACCOUNT, CALENDAR, SETTLEMENT, FEES,
        MARGIN, OPTION_CHAIN, RECONCILIATION, HEALTH, SNAPSHOT, TRADE,
        ORDER_SNAPSHOT, TRADE_SNAPSHOT, REPLAY
    }

    public record VenueDescriptor(String venueId, String environment, String adapterKind,
                                  Set<Capability> capabilities) {
        public VenueDescriptor {
            if (venueId == null || venueId.isBlank()) {
                throw new IllegalArgumentException("venueId is required");
            }
            environment = environment == null || environment.isBlank()
                ? "SHADOW" : environment;
            adapterKind = adapterKind == null || adapterKind.isBlank()
                ? "UNKNOWN" : adapterKind;
            capabilities = Set.copyOf(capabilities);
        }

        /** Compatibility constructor for tests/shadow wiring. */
        public VenueDescriptor(String venueId, Set<Capability> capabilities) {
            this(venueId, "SHADOW", "UNKNOWN", capabilities);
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
        /**
         * Subscribe to venue-scoped market data. The sink is invoked on the
         * implementation's I/O thread and must not block.
         *
         * @param instrumentId exact instrument, or {@code "*"} for all
         */
        AutoCloseable subscribe(String venueId, String instrumentId,
                                Consumer<MarketDataEnvelope> sink);

        default AutoCloseable subscribe(String venueId, Consumer<MarketDataEnvelope> sink) {
            return subscribe(venueId, "*", sink);
        }
    }

    /** Order/trade events delivered after a submission has been accepted. */
    public interface ExecutionSink {
        void onOrderUpdate(OrderUpdateEnvelope update);

        void onTrade(TradeEnvelope trade);
    }

    public interface VenueExecutionPort {
        OrderSubmission submit(OrderRequestEnvelope request);

        CancelSubmission cancel(CancelRequestEnvelope request);

        /**
         * Subscribe to execution events for a venue. Implementations must
         * preserve per-clientOrderId order-update sequence and must never drop
         * order/trade events silently.
         */
        AutoCloseable subscribe(String venueId, ExecutionSink sink);
    }

    public interface VenueAccountPort {
        Snapshot<AccountSnapshot> account(String venueId, String accountId);

        Snapshot<List<PositionSnapshot>> positions(String venueId, String accountId);

        /**
         * Optional real-time position stream. Snapshot remains the bootstrap
         * source; this callback is the runtime source once subscribed.
         */
        default AutoCloseable subscribePositions(String venueId, String accountId,
                                                 Consumer<PositionEnvelope> sink) {
            throw new UnsupportedOperationException("position stream not supported by venue "
                + venueId);
        }
    }

    public interface VenueHealthPort {
        VenueSession session(String venueId, String accountId, String orsId);

        default AutoCloseable subscribe(String venueId, String accountId, String orsId,
                                        Consumer<VenueSessionEnvelope> sink) {
            throw new UnsupportedOperationException("session stream not supported by venue "
                + venueId);
        }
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
