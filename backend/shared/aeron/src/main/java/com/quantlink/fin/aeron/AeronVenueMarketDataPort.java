package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Subscription;
import io.aeron.logbuffer.Header;
import org.agrona.DirectBuffer;
import org.agrona.concurrent.BackoffIdleStrategy;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Aeron-backed {@link VenuePorts.VenueMarketDataPort}.
 *
 * <p>Aeron subscriptions are poll-based by API. This adapter confines that
 * poll to a dedicated I/O thread and invokes venue-scoped sinks per message,
 * so strategy code never sees the Aeron subscription or a latest-value map.</p>
 */
public final class AeronVenueMarketDataPort
    implements VenuePorts.VenueMarketDataPort, AutoCloseable {

    private record Registration(String venueId, String instrumentId,
                                Consumer<MarketDataEnvelope> sink) {
        boolean matches(MarketDataEnvelope envelope) {
            return ("*".equals(venueId) || venueId.equals(envelope.venueId()))
                && ("*".equals(instrumentId) || instrumentId.equals(envelope.instrumentId()));
        }
    }

    private final Subscription subscription;
    private final Thread worker;
    private final CopyOnWriteArrayList<Registration> registrations = new CopyOnWriteArrayList<>();
    private final VenueContractGuards.SequenceTracker sequences =
        new VenueContractGuards.SequenceTracker();
    private final AtomicLong gaps = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();
    private final AtomicLong decodeFailures = new AtomicLong();
    private final Consumer<Throwable> errorHandler;
    private volatile boolean running = true;

    public AeronVenueMarketDataPort(Aeron aeron, String channel, int streamId) {
        this(aeron, channel, streamId, Throwable::printStackTrace);
    }

    public AeronVenueMarketDataPort(Aeron aeron, String channel, int streamId,
                                    Consumer<Throwable> errorHandler) {
        Objects.requireNonNull(aeron, "aeron");
        this.errorHandler = errorHandler == null ? Throwable::printStackTrace : errorHandler;
        this.subscription = aeron.addSubscription(channel, streamId);
        this.worker = new Thread(this::run, "qf-venue-md-" + streamId);
        this.worker.setDaemon(true);
        this.worker.start();
    }

    @Override
    public AutoCloseable subscribe(String venueId, String instrumentId,
                                   Consumer<MarketDataEnvelope> sink) {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        Objects.requireNonNull(sink, "sink");
        Registration registration = new Registration(venueId, instrumentId, sink);
        registrations.add(registration);
        return () -> registrations.remove(registration);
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
        VenueContractGuards.SequenceDecision decision = sequences.observe(key, envelope.seq());
        if (decision == VenueContractGuards.SequenceDecision.DUPLICATE_OR_STALE) {
            duplicates.incrementAndGet();
            return;
        }
        if (decision == VenueContractGuards.SequenceDecision.GAP) {
            gaps.incrementAndGet();
        }

        List<Registration> snapshot = List.copyOf(registrations);
        for (Registration registration : snapshot) {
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
