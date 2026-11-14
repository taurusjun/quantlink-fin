package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.CancelRequestEnvelope;
import com.quantlink.fin.aeron.OrderRequestEnvelope;
import com.quantlink.fin.aeron.OrderUpdateEnvelope;
import com.quantlink.fin.aeron.TradeEnvelope;
import com.quantlink.fin.aeron.VenuePorts;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Aeron execution events exposed through the unified Venue Ports contract.
 * The underlying {@link AeronOrderGateway} remains the single writer and the
 * owner of the local order/position book.
 */
public final class AeronVenueExecutionPort
    implements VenuePorts.VenueExecutionPort, AutoCloseable {

    private final AeronOrderGateway gateway;
    private final String venueId;
    private final String accountId;
    private final CopyOnWriteArrayList<Registration> registrations =
        new CopyOnWriteArrayList<>();
    private final Map<Long, Long> lastOrderSequence = new ConcurrentHashMap<>();
    private final AutoCloseable listenerRegistration;

    private record Registration(VenuePorts.ExecutionSink sink) {
    }

    public AeronVenueExecutionPort(AeronOrderGateway gateway, String venueId, String accountId) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.venueId = requireText(venueId, "venueId");
        this.accountId = requireText(accountId, "accountId");
        this.listenerRegistration = gateway.addExecutionListener(
            new AeronOrderGateway.ExecutionListener() {
                @Override
                public void onOrderUpdate(OrderUpdateEnvelope update) {
                    if (!accept(update)) return;
                    // sequence is stream-global; this per-order check only
                    // rejects a regression for the same order and never infers
                    // a per-order gap.
                    if (update.sequence() > 0) {
                        Long previous = lastOrderSequence.putIfAbsent(
                            update.clientOrderId(), update.sequence());
                        if (previous != null) {
                            if (update.sequence() <= previous) return;
                            lastOrderSequence.put(update.clientOrderId(), update.sequence());
                        }
                    }
                    for (Registration registration : registrations) {
                        registration.sink().onOrderUpdate(update);
                    }
                }

                @Override
                public void onTrade(TradeEnvelope trade) {
                    if (!accept(trade)) return;
                    for (Registration registration : registrations) {
                        registration.sink().onTrade(trade);
                    }
                }

                private boolean accept(OrderUpdateEnvelope update) {
                    return venueId.equals(update.venueId()) && accountId.equals(update.accountId());
                }

                private boolean accept(TradeEnvelope trade) {
                    return venueId.equals(trade.venueId()) && accountId.equals(trade.accountId());
                }
            });
    }

    @Override
    public VenuePorts.OrderSubmission submit(OrderRequestEnvelope request) {
        requireVenue(request.venueId());
        if (!accountId.equals(request.accountId())) {
            throw new IllegalArgumentException("account mismatch: " + request.accountId());
        }
        try {
            gateway.submit(toIntent(request));
            return new VenuePorts.OrderSubmission(request.requestId(), true, "", false);
        } catch (Exception ex) {
            String reason = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            boolean retryable = reason.contains("backpressure")
                || reason.contains("not connected")
                || reason.contains("disconnected")
                || reason.contains("timeout");
            return new VenuePorts.OrderSubmission(request.requestId(), false, reason, retryable);
        }
    }

    @Override
    public VenuePorts.CancelSubmission cancel(CancelRequestEnvelope request) {
        requireVenue(request.venueId());
        if (!accountId.equals(request.accountId())) {
            throw new IllegalArgumentException("account mismatch: " + request.accountId());
        }
        boolean accepted = gateway.cancel(request.clientOrderId());
        return new VenuePorts.CancelSubmission(request.requestId(), accepted,
            accepted ? "" : "cancel publication rejected", !accepted);
    }

    @Override
    public AutoCloseable subscribe(String requestVenueId, VenuePorts.ExecutionSink sink) {
        requireVenue(requestVenueId);
        Objects.requireNonNull(sink, "sink");
        Registration registration = new Registration(sink);
        registrations.add(registration);
        return () -> registrations.remove(registration);
    }

    private OrderIntent toIntent(OrderRequestEnvelope request) {
        if (request.strategyKey() == null || request.strategyKey().isBlank()) {
            throw new IllegalArgumentException("strategyKey is required for venue submission");
        }
        Side side = switch (request.side()) {
            case "B", "BUY" -> Side.BUY;
            case "S", "SELL" -> Side.SELL;
            default -> throw new IllegalArgumentException("unknown side: " + request.side());
        };
        TimeInForce tif;
        try {
            tif = TimeInForce.valueOf(request.timeInForce() == null
                ? "DAY" : request.timeInForce().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("unknown timeInForce: " + request.timeInForce(), ex);
        }
        boolean market = "MARKET".equalsIgnoreCase(request.orderType());
        return new OrderIntent(request.strategyKey(), request.instrumentId(), side,
            request.price(), request.qty(), market, tif, request.offset());
    }

    private void requireVenue(String requestVenueId) {
        if (!venueId.equals(requestVenueId)) {
            throw new IllegalArgumentException("venue mismatch: " + requestVenueId);
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    @Override
    public void close() {
        try {
            listenerRegistration.close();
        } catch (Exception ignored) {
            // AutoCloseable contract from the listener does not throw.
        }
        registrations.clear();
    }
}
