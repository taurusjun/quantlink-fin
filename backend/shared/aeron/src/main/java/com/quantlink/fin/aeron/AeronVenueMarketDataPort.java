package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Subscription;
import io.aeron.logbuffer.Header;
import org.agrona.DirectBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.quantlink.logging.QuantLinkLog;
import org.agrona.concurrent.BackoffIdleStrategy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Aeron-backed {@link VenuePorts.VenueMarketDataPort}.
 *
 * <p>Aeron subscriptions are poll-based by API. This adapter confines that
 * poll to a dedicated I/O thread and invokes venue-scoped sinks per message,
 * so strategy code never sees the Aeron subscription or a latest-value map.
 * A sequence gap blocks the affected instrument until {@link #resetGap}; it is
 * never silently forwarded.</p>
 */
public final class AeronVenueMarketDataPort
    implements VenuePorts.VenueMarketDataPort, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AeronVenueMarketDataPort.class);

    private record Registration(String venueId, String instrumentId,
                                Consumer<MarketDataEnvelope> sink,
                                Consumer<VenuePorts.MarketDataGap> gapSink) {
        boolean matches(MarketDataEnvelope envelope) {
            return ("*".equals(venueId) || venueId.equals(envelope.venueId()))
                && ("*".equals(instrumentId) || instrumentId.equals(envelope.instrumentId()));
        }

        boolean matchesGap(VenuePorts.MarketDataGap gap) {
            return ("*".equals(venueId) || venueId.equals(gap.venueId()))
                && ("*".equals(instrumentId) || instrumentId.equals(gap.instrumentId()));
        }
    }

    private final Subscription subscription;
    private final Thread worker;
    private final CopyOnWriteArrayList<Registration> registrations = new CopyOnWriteArrayList<>();
    private final VenueContractGuards.SequenceTracker sequences =
        new VenueContractGuards.SequenceTracker();
    private final Set<String> blockedKeys = ConcurrentHashMap.newKeySet();
    private final Set<String> initializedKeys = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> lastEventByVenue = new ConcurrentHashMap<>();
    private final AtomicLong gaps = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();
    private final AtomicLong decodeFailures = new AtomicLong();
    private final Consumer<Throwable> errorHandler;
    private volatile boolean running = true;

    public AeronVenueMarketDataPort(Aeron aeron, String channel, int streamId) {
        this(aeron, channel, streamId, ex -> log.error("Aeron market data port error", QuantLinkLog.event("fin.aeron.transport.market_data_error"), ex));
    }

    public AeronVenueMarketDataPort(Aeron aeron, String channel, int streamId,
                                    Consumer<Throwable> errorHandler) {
        Objects.requireNonNull(aeron, "aeron");
        this.errorHandler = errorHandler == null ? ex -> log.error("Aeron market data port error", QuantLinkLog.event("fin.aeron.transport.market_data_error"), ex) : errorHandler;
        this.subscription = aeron.addSubscription(channel, streamId);
        this.worker = new Thread(this::run, "qf-venue-md-" + streamId);
        this.worker.setDaemon(true);
        this.worker.start();
    }

    @Override
    public AutoCloseable subscribe(String venueId, String instrumentId,
                                   Consumer<MarketDataEnvelope> sink) {
        return subscribe(venueId, instrumentId, sink, gap -> {
        });
    }

    @Override
    public AutoCloseable subscribe(String venueId, String instrumentId,
                                   Consumer<MarketDataEnvelope> sink,
                                   Consumer<VenuePorts.MarketDataGap> gapSink) {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        Objects.requireNonNull(sink, "sink");
        Registration registration = new Registration(venueId, instrumentId, sink,
            gapSink == null ? gap -> {
            } : gapSink);
        registrations.add(registration);
        return () -> registrations.remove(registration);
    }

    /** Clear a blocked key after an external snapshot has been installed. */
    public void resetGap(String venueId, String instrumentId) {
        java.util.function.Predicate<String> match = key -> {
            String[] parts = key.split("\\|", -1);
            return parts.length >= 5 && parts[0].equals(venueId)
                && ("*".equals(instrumentId) || parts[4].equals(instrumentId));
        };
        blockedKeys.removeIf(match);
        initializedKeys.removeIf(match);
    }

    @Override
    public VenuePorts.MarketDataHealth health(String venueId) {
        long last = lastEventByVenue.getOrDefault(venueId, 0L);
        return new VenuePorts.MarketDataHealth(subscription.isConnected(), last,
            gaps.get(), duplicates.get(),
            last <= 0 || System.currentTimeMillis() - last > 2_000);
    }

    private void run() {
        BackoffIdleStrategy idle = new BackoffIdleStrategy(100, 10, 1_000, 1_000_000);
        while (running && !Thread.currentThread().isInterrupted()) {
            int fragments = subscription.poll(this::onFragment, 20);
            idle.idle(fragments);
        }
    }

    private void onFragment(DirectBuffer buffer, int offset, int length, Header header) {
        final MarketDataEnvelope envelope;
        try {
            envelope = MarketDataCodec.decodeEnvelope(buffer, offset);
        } catch (RuntimeException ex) {
            decodeFailures.incrementAndGet();
            errorHandler.accept(ex);
            return;
        }

        VenueContractGuards.SeqKey key = new VenueContractGuards.SeqKey(
            envelope.venueId(), envelope.sourceSessionId(),
            envelope.sourcePublicationEpoch(), envelope.exchange(), envelope.instrumentId());
        String keyText = envelope.sequenceKey();
        if (blockedKeys.contains(keyText)) {
            return;
        }
        VenueContractGuards.SequenceDecision decision = initializedKeys.add(keyText)
            ? sequences.baseline(key, envelope.seq())
            : sequences.observe(key, envelope.seq());
        if (decision == VenueContractGuards.SequenceDecision.DUPLICATE_OR_STALE) {
            duplicates.incrementAndGet();
            return;
        }
        if (decision == VenueContractGuards.SequenceDecision.GAP) {
            gaps.incrementAndGet();
            blockedKeys.add(keyText);
            VenuePorts.MarketDataGap gap = new VenuePorts.MarketDataGap(
                envelope.venueId(), envelope.sourceSessionId(),
                envelope.sourcePublicationEpoch(), envelope.exchange(),
                envelope.instrumentId(), Math.max(0, envelope.seq() - 1), envelope.seq());
            for (Registration registration : registrations) {
                if (!registration.matchesGap(gap)) continue;
                try {
                    registration.gapSink().accept(gap);
                } catch (RuntimeException ex) {
                    errorHandler.accept(ex);
                }
            }
            return;
        }

        lastEventByVenue.put(envelope.venueId(), System.currentTimeMillis());
        for (Registration registration : registrations) {
            if (!registration.matches(envelope)) continue;
            try {
                registration.sink().accept(envelope);
            } catch (RuntimeException ex) {
                errorHandler.accept(ex);
            }
        }
    }

    public long gapCount() {
        return gaps.get();
    }

    public long duplicateCount() {
        return duplicates.get();
    }

    public long decodeFailureCount() {
        return decodeFailures.get();
    }

    public boolean isConnected() {
        return subscription.isConnected();
    }

    @Override
    public void close() {
        running = false;
        worker.interrupt();
        subscription.close();
        try {
            worker.join(1_000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
