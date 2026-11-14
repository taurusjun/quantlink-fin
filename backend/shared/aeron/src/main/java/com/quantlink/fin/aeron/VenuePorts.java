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

    public record OrderSubmission(String requestId, boolean acceptedForPublication,
                                  String reason, boolean retryable) {
        public OrderSubmission {
            requestId = requestId == null ? "" : requestId;
            reason = reason == null ? "" : reason;
        }

        public OrderSubmission(String requestId, boolean acceptedForPublication) {
            this(requestId, acceptedForPublication, "", false);
        }
    }

    public record CancelSubmission(String requestId, boolean acceptedForPublication,
                                   String reason, boolean retryable) {
        public CancelSubmission {
            requestId = requestId == null ? "" : requestId;
            reason = reason == null ? "" : reason;
        }

        public CancelSubmission(String requestId, boolean acceptedForPublication) {
            this(requestId, acceptedForPublication, "", false);
        }
    }

    public record Snapshot<T>(T value, Instant asOf, boolean stale, long staleAfterMs,
                              String tradingDay, String snapshotId, String source) {
        public Snapshot {
            if (asOf == null) asOf = Instant.EPOCH;
            tradingDay = tradingDay == null ? "" : tradingDay;
            snapshotId = snapshotId == null ? "" : snapshotId;
            source = source == null ? "" : source;
            staleAfterMs = Math.max(0, staleAfterMs);
        }

        /** Compatibility constructor; callers must still set stale explicitly. */
        public Snapshot(T value, Instant asOf, boolean stale) {
            this(value, asOf, stale, 0, "", "", "");
        }
    }

    public record AccountSnapshot(String venueId, String accountId, double balance,
                                  double available, String tradingDay, String snapshotId,
                                  String source, Instant asOf) {
        public AccountSnapshot {
            venueId = venueId == null ? "" : venueId;
            accountId = accountId == null ? "" : accountId;
            tradingDay = tradingDay == null ? "" : tradingDay;
            snapshotId = snapshotId == null ? "" : snapshotId;
            source = source == null ? "" : source;
            if (asOf == null) asOf = Instant.EPOCH;
        }

        public AccountSnapshot(String accountId, double balance, double available, Instant asOf) {
            this("", accountId, balance, available, "", "", "", asOf);
        }
    }

    public record PositionSnapshot(String venueId, String exchange, String accountId,
                                   String instrumentId, long longQty, long shortQty,
                                   long todayLong, long todayShort, long yesterdayLong,
                                   long yesterdayShort, double avgPrice, double longAvgPrice,
                                   double shortAvgPrice, double settlementPrice,
                                   String environment, String snapshotId, String source,
                                   Instant asOf) {
        public PositionSnapshot {
            venueId = venueId == null ? "" : venueId;
            exchange = exchange == null ? "" : exchange;
            accountId = accountId == null ? "" : accountId;
            instrumentId = instrumentId == null ? "" : instrumentId;
            environment = environment == null ? "" : environment;
            snapshotId = snapshotId == null ? "" : snapshotId;
            source = source == null ? "" : source;
            if (asOf == null) asOf = Instant.EPOCH;
        }

        /** Compatibility constructor; venue/session metadata is filled by the port. */
        public PositionSnapshot(String accountId, String instrumentId, long longQty,
                                long shortQty, double avgPrice) {
            this("", "", accountId, instrumentId, longQty, shortQty, 0, 0, 0, 0,
                avgPrice, 0, 0, 0, "", "", "", Instant.EPOCH);
        }

        public long netQty() {
            return longQty - shortQty;
        }
    }

    public record VenueSession(String venueId, String accountId, String orsId,
                               long sourceSessionId, long publicationEpoch,
                               long fencingToken, String tradingDay, String loginState,
                               String settlementState, long leaseExpiryMillis,
                               String adapterSessionId, String state, String reason,
                               Instant asOf) {
        public VenueSession {
            venueId = venueId == null ? "" : venueId;
            accountId = accountId == null ? "" : accountId;
            orsId = orsId == null ? "" : orsId;
            tradingDay = tradingDay == null ? "" : tradingDay;
            loginState = loginState == null ? "" : loginState;
            settlementState = settlementState == null ? "" : settlementState;
            adapterSessionId = adapterSessionId == null ? "" : adapterSessionId;
            state = state == null ? "" : state;
            reason = reason == null ? "" : reason;
            if (asOf == null) asOf = Instant.EPOCH;
        }

        public VenueSession(String venueId, String accountId, String orsId,
                            long sourceSessionId, long publicationEpoch,
                            long fencingToken, String state, Instant asOf) {
            this(venueId, accountId, orsId, sourceSessionId, publicationEpoch, fencingToken,
                "", "", "", 0, "", state, "", asOf);
        }
    }

    public interface VenueRegistryPort {
        VenueDescriptor require(String venueId);

        List<VenueDescriptor> list(Capability capability);
    }

    public record MarketDataGap(String venueId, long sourceSessionId,
                                long sourcePublicationEpoch, String exchange,
                                String instrumentId, long expectedSeq, long actualSeq) {
    }

    public record MarketDataHealth(boolean connected, long lastEventMillis,
                                   long gapCount, long duplicateCount, boolean stale) {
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

        /**
         * Optional gap notification. An implementation must stop delivering
         * the affected instrument after a gap until an explicit snapshot/reset
         * is applied; it must not silently continue.
         */
        default AutoCloseable subscribe(String venueId, String instrumentId,
                                        Consumer<MarketDataEnvelope> sink,
                                        Consumer<MarketDataGap> gapSink) {
            return subscribe(venueId, instrumentId, sink);
        }

        default MarketDataHealth health(String venueId) {
            return new MarketDataHealth(false, 0, 0, 0, true);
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
