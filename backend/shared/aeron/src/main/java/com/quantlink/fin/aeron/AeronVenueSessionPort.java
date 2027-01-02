package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Subscription;
import io.aeron.logbuffer.Header;
import org.agrona.DirectBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.quantlink.logging.QuantLinkLog;
import org.agrona.concurrent.BackoffIdleStrategy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Aeron-backed VenueSession/health port. Session frames carry the authoritative
 * trading day and lease/fencing context for execution attribution.
 */
public final class AeronVenueSessionPort
    implements VenuePorts.VenueHealthPort, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AeronVenueSessionPort.class);

    private record Registration(String venueId, String accountId, String orsId,
                                Consumer<VenueSessionEnvelope> sink) {
        boolean matches(VenueSessionEnvelope session) {
            return ("*".equals(venueId) || venueId.equals(session.venueId()))
                && ("*".equals(accountId) || accountId.equals(session.accountId()))
                && ("*".equals(orsId) || orsId.equals(session.orsId()));
        }
    }

    private final Subscription subscription;
    private final Thread worker;
    private final CopyOnWriteArrayList<Registration> registrations = new CopyOnWriteArrayList<>();
    private final Map<String, VenueSessionEnvelope> latest = new ConcurrentHashMap<>();
    private final Map<String, VenueContractGuards.EpochGuard> epochs = new ConcurrentHashMap<>();
    private final AtomicLong decodeFailures = new AtomicLong();
    private final Consumer<Throwable> errorHandler;
    private volatile boolean running = true;

    public AeronVenueSessionPort(Aeron aeron, String channel, int streamId) {
        this(aeron, channel, streamId, ex -> log.error("Aeron session port error", QuantLinkLog.event("fin.aeron.transport.session_port_error"), ex));
    }

    public AeronVenueSessionPort(Aeron aeron, String channel, int streamId,
                                 Consumer<Throwable> errorHandler) {
        Objects.requireNonNull(aeron, "aeron");
        this.errorHandler = errorHandler == null ? ex -> log.error("Aeron session port error", QuantLinkLog.event("fin.aeron.transport.session_port_error"), ex) : errorHandler;
        this.subscription = aeron.addSubscription(channel, streamId);
        this.worker = new Thread(this::run, "qf-venue-session-" + streamId);
        this.worker.setDaemon(true);
        this.worker.start();
    }

    @Override
    public VenuePorts.VenueSession session(String venueId, String accountId, String orsId) {
        VenueSessionEnvelope value = latest.get(key(venueId, accountId, orsId));
        if (value == null) return null;
        return new VenuePorts.VenueSession(value.venueId(), value.accountId(), value.orsId(),
            value.sourceSessionId(), value.sourcePublicationEpoch(), value.fencingToken(),
            value.tradingDay(), value.loginState(), value.settlementState(),
            value.leaseExpiryMillis(), value.adapterSessionId(), value.state(), value.reason(),
            Instant.ofEpochMilli(value.timestampNanos() / 1_000_000L));
    }

    @Override
    public AutoCloseable subscribe(String venueId, String accountId, String orsId,
                                   Consumer<VenueSessionEnvelope> sink) {
        Objects.requireNonNull(sink, "sink");
        Registration registration = new Registration(
            venueId == null ? "*" : venueId,
            accountId == null ? "*" : accountId,
            orsId == null ? "*" : orsId, sink);
        registrations.add(registration);
        return () -> registrations.remove(registration);
    }

    public VenueSessionEnvelope latest(String venueId, String accountId, String orsId) {
        return latest.get(key(venueId, accountId, orsId));
    }

    private void run() {
        BackoffIdleStrategy idle = new BackoffIdleStrategy(100, 10, 1_000, 1_000_000);
        while (running && !Thread.currentThread().isInterrupted()) {
            int fragments = subscription.poll(this::onFragment, 20);
            idle.idle(fragments);
        }
    }

    private void onFragment(DirectBuffer buffer, int offset, int length, Header header) {
        final VenueSessionEnvelope session;
        try {
            session = VenueSessionCodec.decode(buffer, offset);
        } catch (RuntimeException ex) {
            decodeFailures.incrementAndGet();
            errorHandler.accept(ex);
            return;
        }
        String key = key(session.venueId(), session.accountId(), session.orsId());
        VenueContractGuards.EpochGuard guard =
            epochs.computeIfAbsent(key, ignored -> new VenueContractGuards.EpochGuard());
        if (!guard.accept(session.sourceSessionId(), session.sourcePublicationEpoch())) {
            return;
        }
        latest.put(key, session);
        for (Registration registration : List.copyOf(registrations)) {
            if (!registration.matches(session)) continue;
            try {
                registration.sink().accept(session);
            } catch (RuntimeException ex) {
                errorHandler.accept(ex);
            }
        }
    }

    public long decodeFailureCount() {
        return decodeFailures.get();
    }

    public boolean isConnected() {
        return subscription.isConnected();
    }

    private static String key(String venueId, String accountId, String orsId) {
        return venueId + "|" + accountId + "|" + orsId;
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
