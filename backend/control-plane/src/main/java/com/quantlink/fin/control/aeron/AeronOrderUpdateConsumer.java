package com.quantlink.fin.control.aeron;

import com.quantlink.logging.OrderLog;
import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.ledger.ExecutionLedgerService;
import com.quantlink.fin.control.telemetry.TelemetryService;
import com.quantlink.fin.telemetry.TelemetryEvent;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.TradingCalendarService;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.OrderRequestV2Decoder;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import com.quantlink.fin.sbe.TradeV2Decoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Consumes ORS/CTP adapter order updates and trades and writes them back to
 * the control-plane database. This keeps the CTP venue visible in the UI.
 */
@Component
public class AeronOrderUpdateConsumer {
    private static final Logger log = LoggerFactory.getLogger(AeronOrderUpdateConsumer.class);

    private final AeronOrderMapper orders;
    private final AuditMapper auditMapper;
    private final ExecutionLedgerService executionLedger;
    private final TelemetryService telemetry;
    private final MarketDataBroadcaster broadcaster;
    private final TradingCalendarService tradingCalendar;
    private final com.quantlink.fin.control.mapper.SystemAlertMapper alerts;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private Subscription updates;
    private Subscription trades;
    private final List<Subscription> orderSubscriptions = new ArrayList<>();
    private final List<Subscription> updateSubscriptions = new ArrayList<>();
    private final List<Subscription> tradeSubscriptions = new ArrayList<>();
    private Thread worker;
    private volatile boolean running;
    private volatile boolean stopped;
    private volatile long lastCheckpointMs;

    private record PendingUpdate(String status, int filledQty, String reason,
                                 String requestId, long eventTimestamp, long sequence,
                                 String exchangeOrderId) {
    }

    private record PendingTrade(String tradeId, long clientOrderId, String instrumentId,
                                String side, double price, int qty, String requestId,
                                String accountId) {
    }

    private final Map<Long, PendingUpdate> pendingUpdates = new ConcurrentHashMap<>();
    private final Map<Long, Integer> updateAttempts = new ConcurrentHashMap<>();
    private final Map<String, Integer> tradeAttempts = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<byte[]> pendingOrderRequests = new ConcurrentLinkedQueue<>();
    private final Map<Long, ConcurrentLinkedQueue<PendingTrade>> pendingTrades =
        new ConcurrentHashMap<>();

    public AeronOrderUpdateConsumer(AeronOrderMapper orders,
                                    AuditMapper auditMapper,
                                    ExecutionLedgerService executionLedger,
                                    TelemetryService telemetry,
                                    MarketDataBroadcaster broadcaster,
                                    TradingCalendarService tradingCalendar,
                                    com.quantlink.fin.control.mapper.SystemAlertMapper alerts,
                                    @Value("${qf.aeron.enabled:false}") boolean enabled,
                                    @Value("${qf.aeron.dir:}") String aeronDir) {
        this.orders = orders;
        this.auditMapper = auditMapper;
        this.executionLedger = executionLedger;
        this.telemetry = telemetry;
        this.broadcaster = broadcaster;
        this.tradingCalendar = tradingCalendar;
        this.alerts = alerts;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        if (connect()) return;
        // The media driver may come up after the control plane (a Windows host starts
        // both at logon): keep trying instead of recording no execution at all.
        Thread retry = new Thread(() -> {
            while (!stopped && !running) {
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException ex) {
                    return;
                }
                if (!stopped) connect();
            }
        }, "qf-order-updates-connect");
        retry.setDaemon(true);
        retry.start();
    }

    /** Connects to the media driver and starts the worker; false (logged) when the driver is not there. */
    private synchronized boolean connect() {
        if (running || stopped) return running;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) {
                context.aeronDirectoryName(aeronDir);
            }
            aeron = Aeron.connect(context);
            Set<String> seen = new HashSet<>();
            updates = subscribe(aeron, updateSubscriptions, seen,
                AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
            trades = subscribe(aeron, tradeSubscriptions, seen,
                AeronStreams.CHANNEL, AeronStreams.TRADE);
            subscribe(aeron, orderSubscriptions, seen,
                AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
            for (Map<String, Object> row : orders.listRoutes()) {
                subscribe(aeron, orderSubscriptions, seen,
                    string(row.get("order_channel")), integer(row.get("order_stream")));
                subscribe(aeron, updateSubscriptions, seen,
                    string(row.get("update_channel")), integer(row.get("update_stream")));
                subscribe(aeron, tradeSubscriptions, seen,
                    string(row.get("trade_channel")), integer(row.get("trade_stream")));
            }
            running = true;
            worker = new Thread(this::run, "qf-order-updates");
            worker.setDaemon(true);
            worker.start();
            log.info("[order-update] connected to the media driver at {}: {} update / {} trade streams", (aeronDir == null || aeronDir.isBlank() ? "(default dir)" : aeronDir), updateSubscriptions.size(), tradeSubscriptions.size(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
            return true;
        } catch (Exception ex) {
            orderSubscriptions.forEach(Subscription::close);
            updateSubscriptions.forEach(Subscription::close);
            tradeSubscriptions.forEach(Subscription::close);
            orderSubscriptions.clear();
            updateSubscriptions.clear();
            tradeSubscriptions.clear();
            if (aeron != null) aeron.close();
            aeron = null;
            log.error("[order-update] no media driver at {}, orders and fills are not recorded; retrying every 10s: {}", (aeronDir == null || aeronDir.isBlank() ? "(default dir)" : aeronDir), ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
            return false;
        }
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            for (Subscription orderSubscription : orderSubscriptions) {
                orderSubscription.poll((buffer, offset, length, header) -> {
                    byte[] raw = new byte[length];
                    buffer.getBytes(offset, raw, 0, length);
                    try {
                        applyOrderRequest(new OrderRequestV2Decoder()
                            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder()));
                    } catch (RuntimeException ex) {
                        log.error("[order-request] failed; queued for retry: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
                        if (pendingOrderRequests.size() < 1000) pendingOrderRequests.add(raw);
                        recordFailure("ORDER_REQUEST", clientOrderId(raw), raw, ex);
                    }
                }, 10);
            }
            for (Subscription update : updateSubscriptions) {
            update.poll((buffer, offset, length, header) -> {
                try {
                    OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder()
                        .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                    String status = decoder.status().name();
                    String reason = decoder.reason();
                    if ("NEW".equals(status) && "ACCEPTED".equals(reason)) {
                        status = "OPEN";
                    }
                    if (reason.startsWith("CANCEL_FAILED:")) {
                        status = "CANCEL_FAILED";
                        reason = reason.substring("CANCEL_FAILED:".length());
                    }
                    if (rejectIfStale(decoder)) {
                        emitOrder(decoder.clientOrderId(), "FENCED", "stale/fenced update");
                        broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"order-fenced\"}");
                        return;
                    }
                    String exchangeOrderId = decoder.exchangeOrderId();
                    int updated = orders.applyOrderUpdate(status, decoder.filledQty(), reason,
                        decoder.clientOrderId(), decoder.requestId(), decoder.timestamp(),
                        decoder.sequence(), exchangeOrderId);
                    if (updated == 0) {
                        pendingUpdates.put(decoder.clientOrderId(),
                            new PendingUpdate(status, decoder.filledQty(), reason,
                                decoder.requestId(), decoder.timestamp(), decoder.sequence(),
                                exchangeOrderId));
                    }
                    Map<String, Object> updatedOrder = emitOrder(decoder.clientOrderId(), status, reason);
                    if (updatedOrder != null) {
                        logOrderLifecycle("fin.control.order.updated", updatedOrder, decoder.clientOrderId(),
                            status, decoder.filledQty(), reason);
                    }
                    broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"order-update\"}");
                } catch (RuntimeException ex) {
                    log.error("[order-update] failed; queued for retry: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
                    // Keep the update in memory until the DB accepts it. The
                    // durable replay path remains the final recovery net.
                    if (ex instanceof RuntimeException) {
                        try {
                            OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder()
                                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                            pendingUpdates.put(decoder.clientOrderId(),
                                new PendingUpdate(decoder.status().name(), decoder.filledQty(),
                                    decoder.reason(), decoder.requestId(), decoder.timestamp(),
                                    decoder.sequence(), decoder.exchangeOrderId()));
                            recordFailure("ORDER_UPDATE", Long.toString(decoder.clientOrderId()),
                                copy(buffer, offset, length), ex);
                        } catch (RuntimeException ignored) { }
                    }
                }
            }, 10);
            }
            for (Subscription tradeSubscription : tradeSubscriptions) {
            tradeSubscription.poll((buffer, offset, length, header) -> {
                try {
                    TradeV2Decoder decoder = new TradeV2Decoder()
                        .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                    applyTrade(decoder.tradeId(), decoder.clientOrderId(),
                        decoder.instrumentId(), decoder.side() == com.quantlink.fin.sbe.Side.BUY
                            ? "B" : "S",
                        decoder.price(), decoder.qty(), decoder.requestId(), decoder.accountId());
                } catch (RuntimeException ex) {
                    log.error("[trade] failed; queued for retry: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
                    try {
                        TradeV2Decoder decoder = new TradeV2Decoder()
                            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                        ConcurrentLinkedQueue<PendingTrade> queue = pendingTrades
                            .computeIfAbsent(decoder.clientOrderId(), ignored -> new ConcurrentLinkedQueue<>());
                        if (queue.size() < 1000) {
                            queue.add(new PendingTrade(decoder.tradeId(), decoder.clientOrderId(),
                                decoder.instrumentId(), decoder.side() == com.quantlink.fin.sbe.Side.BUY
                                    ? "B" : "S", decoder.price(), decoder.qty(), decoder.requestId(),
                                decoder.accountId()));
                        }
                        recordFailure("TRADE", decoder.tradeId(),
                            copy(buffer, offset, length), ex);
                    } catch (RuntimeException ignored) { }
                }
            }, 10);
            }
            retryPending();
            checkpoint();
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void retryPending() {
        byte[] raw;
        while ((raw = pendingOrderRequests.poll()) != null) {
            try {
                UnsafeBuffer buffer = new UnsafeBuffer(raw);
                OrderRequestV2Decoder request = new OrderRequestV2Decoder().wrapAndApplyHeader(
                    buffer, 0, new MessageHeaderDecoder());
                applyOrderRequest(request);
                orders.resolveConsumerFailure("ORDER_REQUEST",
                    Long.toString(request.clientOrderId()));
            } catch (RuntimeException ex) {
                if (pendingOrderRequests.size() < 1000) pendingOrderRequests.add(raw);
                log.error("[order-request] retry failed: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
                break;
            }
        }
        for (Map.Entry<Long, PendingUpdate> entry : new ArrayList<>(pendingUpdates.entrySet())) {
            PendingUpdate update = entry.getValue();
            try {
                if (orders.applyOrderUpdate(update.status(), update.filledQty(), update.reason(),
                    entry.getKey(), update.requestId(), update.eventTimestamp(),
                    update.sequence(), update.exchangeOrderId()) > 0) {
                    pendingUpdates.remove(entry.getKey());
                    orders.resolveConsumerFailure("ORDER_UPDATE", Long.toString(entry.getKey()));
                }
            } catch (RuntimeException ex) {
                log.error("[order-update] retry failed: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
                break;
            }
        }
        for (Map.Entry<Long, ConcurrentLinkedQueue<PendingTrade>> entry :
            new ArrayList<>(pendingTrades.entrySet())) {
            PendingTrade trade;
            while ((trade = entry.getValue().poll()) != null) {
                int attempts = tradeAttempts.merge(trade.tradeId(), 1, Integer::sum);
                if (attempts > 5) {
                    tradeAttempts.remove(trade.tradeId());
                    // Never drop a fill: park it as UNASSIGNED / dead letter so
                    // it stays visible for attribution and reconciliation.
                    executionLedger.recordUnassigned(trade.tradeId(), trade.clientOrderId(),
                        trade.instrumentId(), trade.side(), trade.price(), trade.qty(),
                        trade.accountId());
                    continue;
                }
                try {
                    applyTrade(trade.tradeId(), trade.clientOrderId(), trade.instrumentId(),
                        trade.side(), trade.price(), trade.qty(), trade.requestId(),
                        trade.accountId());
                    tradeAttempts.remove(trade.tradeId());
                    orders.resolveConsumerFailure("TRADE", trade.tradeId());
                } catch (RuntimeException ex) {
                    entry.getValue().add(trade);
                    log.error("[trade] retry failed: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
                    break;
                }
            }
            for (String tradeId : tradeAttempts.keySet()) {
                if (entry.getValue().stream().noneMatch(t -> t.tradeId().equals(tradeId))) {
                    tradeAttempts.remove(tradeId);
                }
            }
            if (entry.getValue().isEmpty()) pendingTrades.remove(entry.getKey());
        }
    }

    private static final class UnknownOrderException extends RuntimeException {
        UnknownOrderException(String message) {
            super(message);
        }
    }

    private void checkpoint() {
        long now = System.currentTimeMillis();
        if (now - lastCheckpointMs < 1_000) return;
        lastCheckpointMs = now;
        // Only advance the durable replay position when every event seen so
        // far is committed. A failed DB write keeps the checkpoint behind the
        // failure so a restart replays the event instead of losing it.
        if (hasPending()) return;
        for (Subscription subscription : updateSubscriptions) {
            recordPosition(subscription);
        }
        for (Subscription subscription : tradeSubscriptions) {
            recordPosition(subscription);
        }
        for (Subscription subscription : orderSubscriptions) {
            recordPosition(subscription);
        }
    }

    private void recordFailure(String type, String key, byte[] raw, RuntimeException ex) {
        try {
            String payload = java.util.Base64.getEncoder().encodeToString(raw);
            orders.insertConsumerFailure("control-plane", 0, type,
                key == null ? "" : key, payload,
                ex.getMessage() == null ? ex.toString() : ex.getMessage());
        } catch (RuntimeException ignored) {
            // If the DB is down this insert also fails; the replay checkpoint
            // still holds back, so recovery does not depend on this row.
        }
    }

    private static String clientOrderId(byte[] raw) {
        try {
            UnsafeBuffer buffer = new UnsafeBuffer(raw);
            return Long.toString(new OrderRequestV2Decoder().wrapAndApplyHeader(
                buffer, 0, new MessageHeaderDecoder()).clientOrderId());
        } catch (RuntimeException ex) {
            return "";
        }
    }

    private static byte[] copy(org.agrona.DirectBuffer buffer, int offset, int length) {
        byte[] raw = new byte[length];
        buffer.getBytes(offset, raw, 0, length);
        return raw;
    }

    private boolean hasPending() {
        if (!pendingOrderRequests.isEmpty() || !pendingUpdates.isEmpty()) return true;
        for (ConcurrentLinkedQueue<PendingTrade> queue : pendingTrades.values()) {
            if (!queue.isEmpty()) return true;
        }
        return false;
    }

    private void recordPosition(Subscription subscription) {
        try {
            if (subscription.imageCount() == 0) return;
            long position = 0;
            for (int i = 0; i < subscription.imageCount(); i++) {
                position = Math.max(position, subscription.imageAtIndex(i).position());
            }
            if (position > 0) {
                orders.upsertConsumerPosition("control-plane",
                    subscription.streamId(), position);
            }
        } catch (Exception ex) {
            log.error("[aeron] checkpoint failed", QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"), ex);
        }
    }

    private void applyOrderRequest(OrderRequestV2Decoder request) {
        applyOrderRequest(request.clientOrderId(), request.requestId(), request.accountId(),
            request.strategyKey(), request.instrumentId(), request.side(), request.offsetFlag(),
            request.price(), request.qty(), request.routeId(), request.fencingToken(),
            request.deploymentId(), request.deploymentGeneration(), request.orderEpoch());
    }

    private void applyOrderRequest(long clientOrderId, String requestId, String accountId,
                                   String strategyKey, String instrumentId,
                                   com.quantlink.fin.sbe.Side sideEnum,
                                   com.quantlink.fin.sbe.Offset offsetEnum,
                                   double price, int qty, String requestRouteId,
                                   long fencingToken, long deploymentId,
                                   long deploymentGeneration, long orderEpoch) {
        if (orders.findOrder(clientOrderId) != null) {
            replayPending(clientOrderId);
            return;
        }
        Map<String, Object> route = orders.findRunningRoute(accountId);
        if (route == null) {
            log.error("[order-request] no RUNNING ORS for account {} clientOrderId={}", accountId, clientOrderId, QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"));
            return;
        }
        String strategyId = normalizeStrategyId(strategyKey);
        String side = sideEnum == com.quantlink.fin.sbe.Side.BUY ? "B" : "S";
        String offset = switch (offsetEnum) {
            case CLOSE -> "CLOSE";
            case CLOSE_TODAY -> "CLOSE_TODAY";
            case CLOSE_YESTERDAY -> "CLOSE_YESTERDAY";
            default -> "OPEN";
        };
        String venue = route.get("venue_id") == null ? "SIM" : String.valueOf(route.get("venue_id"));
        String orsId = route.get("route_id") == null ? null : String.valueOf(route.get("route_id"));
        String routeId = requestRouteId == null || requestRouteId.isBlank() ? null : requestRouteId;
        int inserted = orders.insertOrderFromAeron(clientOrderId, requestId, strategyId,
            accountId, instrumentId, side, offset, price, qty,
            venue, orsId, routeId, fencingToken, deploymentId,
            deploymentGeneration, orderEpoch,
            tradingCalendar.tradingDayForNow().toString());
        if (inserted > 0 && requestId != null && !requestId.isBlank()) {
            auditMapper.insertWithRequest("runtime-runner", "STRATEGY_ORDER",
                strategyId == null ? "" : strategyId, "{}", requestId);
        }
        replayPending(clientOrderId);
        Map<String, Object> insertedOrder = emitOrder(clientOrderId, "NEW", "");
        if (insertedOrder != null) {
            logOrderLifecycle("fin.control.order.accepted", insertedOrder, clientOrderId,
                "NEW", 0, null);
        }
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"order-request\"}");
    }

    /**
     * Reject updates from an old ORS instance or an older deployment generation.
     * v1 producers that do not populate these fields send 0/0 and remain valid.
     */
    boolean rejectIfStale(OrderUpdateV2Decoder decoder) {
        Map<String, Object> order = orders.findOrder(decoder.clientOrderId());
        if (order == null) return false;
        long fencing = number(order.get("fencing_token"));
        long incomingFencing = decoder.fencingToken();
        if (fencing > 0 && incomingFencing > 0 && fencing != incomingFencing) {
            String message = "fencing token mismatch: order=" + decoder.clientOrderId()
                + " expected=" + fencing + " got=" + incomingFencing;
            orders.markRejectedUpdate(decoder.clientOrderId(), "FENCED", message);
            raiseOrderAlert("ORDER_FENCED", message, decoder.clientOrderId());
            return true;
        }
        long generation = number(order.get("deployment_generation"));
        long incomingGeneration = decoder.deploymentGeneration();
        // P0-05: the CTP adapter and SimVenue now echo the deployment context,
        // so any mismatch (including a 0 from an old producer) is stale.
        if (generation > 0 && incomingGeneration != generation) {
            String message = "deployment generation behind: order=" + decoder.clientOrderId()
                + " expected=" + generation + " got=" + incomingGeneration;
            orders.markRejectedUpdate(decoder.clientOrderId(), "STALE_UPDATE", message);
            raiseOrderAlert("ORDER_STALE_UPDATE", message, decoder.clientOrderId());
            return true;
        }
        long epoch = number(order.get("order_epoch"));
        long incomingEpoch = decoder.orderEpoch();
        if (epoch > 0 && incomingEpoch != epoch) {
            String message = "order epoch behind: order=" + decoder.clientOrderId()
                + " expected=" + epoch + " got=" + incomingEpoch;
            orders.markRejectedUpdate(decoder.clientOrderId(), "STALE_UPDATE", message);
            raiseOrderAlert("ORDER_STALE_UPDATE", message, decoder.clientOrderId());
            return true;
        }
        return false;
    }

    private void raiseOrderAlert(String name, String message, long clientOrderId) {
        try {
            alerts.raise(name, "P1", message, clientOrderId,
                "/runbooks/system-alerts#orders");
        } catch (RuntimeException ex) {
            log.error("[order] alert raise failed: {} {}", name, message, QuantLinkLog.event("fin.control.order.aeron_order_update_consumer"), ex);
        }
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }
    private static void logOrderLifecycle(String event, Map<String, Object> order, long clientOrderId,
                                          String status, int filledQty, String reason) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("client_order_id", clientOrderId);
        fields.put("request_id", order.get("request_id") == null ? "" : String.valueOf(order.get("request_id")));
        fields.put("account_id", order.get("account_id") == null ? "" : String.valueOf(order.get("account_id")));
        fields.put("strategy_id", order.get("strategy_id") == null ? "" : String.valueOf(order.get("strategy_id")));
        fields.put("instrument_id", order.get("instrument_id") == null ? "" : String.valueOf(order.get("instrument_id")));
        fields.put("status", status == null ? "" : status);
        fields.put("side", order.get("side") == null ? "" : String.valueOf(order.get("side")));
        fields.put("offset", order.get("offset_flag") == null ? "" : String.valueOf(order.get("offset_flag")));
        fields.put("price", order.get("price") == null ? 0 : order.get("price"));
        Object qty = order.get("qty");
        fields.put("quantity", qty == null ? 0 : qty);
        fields.put("filled_quantity", filledQty);
        fields.put("remaining_quantity", qty instanceof Number n ? Math.max(0, n.intValue() - filledQty) : 0);
        fields.put("reason", reason == null ? "" : reason);
        log.info(event, OrderLog.event(event, fields));
    }


    private Map<String, Object> emitOrder(long clientOrderId, String status, String reason) {
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) return null;
        String side = String.valueOf(order.get("side"));
        String instrument = String.valueOf(order.get("instrument_id"));
        telemetry.write(new TelemetryEvent.OrderEvent(java.time.Instant.now(), clientOrderId,
            String.valueOf(order.get("account_id")), instrument, side, "LIMIT", status,
            ((Number) order.getOrDefault("price", 0)).doubleValue(),
            ((Number) order.getOrDefault("qty", 0)).intValue(),
            0, reason == null ? "" : reason, "aeron"));
        return order;
    }

    private void replayPending(long clientOrderId) {
        PendingUpdate update = pendingUpdates.remove(clientOrderId);
        if (update != null) {
            orders.applyOrderUpdate(update.status(), update.filledQty(), update.reason(),
                clientOrderId, update.requestId(), update.eventTimestamp(), update.sequence(),
                update.exchangeOrderId());
        }
        ConcurrentLinkedQueue<PendingTrade> trades = pendingTrades.remove(clientOrderId);
        if (trades != null) {
            PendingTrade trade;
            while ((trade = trades.poll()) != null) {
                applyTrade(trade.tradeId(), trade.clientOrderId(), trade.instrumentId(),
                    trade.side(), trade.price(), trade.qty(), trade.requestId(),
                    trade.accountId());
            }
        }
    }

    private void applyTrade(String tradeId, long clientOrderId, String tradeInstrument,
                            String tradeSide, double tradePrice, int tradeQty,
                            String tradeRequestId, String accountId) {
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) {
            // Let retryPending keep this at the head of its queue; re-adding
            // here would spin through the same trade without a delay.
            throw new UnknownOrderException("order not found: " + clientOrderId);
        }
        // Trade + ledger + strategy/account positions are one transaction.
        if (!executionLedger.applyTrade(tradeId, clientOrderId, tradeInstrument,
            tradeSide, tradePrice, tradeQty, tradeRequestId, accountId)) {
            return;
        }
        Map<String, Object> tradedOrder = orders.findOrder(clientOrderId);
        if (tradedOrder != null) {
            int filledQty = tradedOrder.get("filled_qty") instanceof Number number
                ? number.intValue() : 0;
            logOrderLifecycle("fin.control.order.trade", tradedOrder, clientOrderId,
                String.valueOf(tradedOrder.get("status")), filledQty, null);
        }
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"trade\"}");
    }

    private static Subscription subscribe(Aeron aeron, List<Subscription> target,
                                          Set<String> seen,
                                          String channel, int stream) {
        if (aeron == null || stream <= 0) return null;
        String key = (channel == null || channel.isBlank() ? AeronStreams.CHANNEL : channel)
            + "|" + stream;
        if (!seen.add(key)) return null;
        Subscription subscription = aeron.addSubscription(
            channel == null || channel.isBlank() ? AeronStreams.CHANNEL : channel, stream);
        target.add(subscription);
        return subscription;
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String normalizeStrategyId(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        while (normalized.startsWith("\"")) normalized = normalized.substring(1);
        while (normalized.endsWith("\"")) normalized = normalized.substring(0, normalized.length() - 1);
        return normalized.isBlank() ? null : normalized;
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    @PreDestroy
    public synchronized void stop() {
        stopped = true;
        running = false;
        if (!AeronWorker.stop(worker, 5000, log, "order-update")) return;
        orderSubscriptions.forEach(Subscription::close);
        updateSubscriptions.forEach(Subscription::close);
        tradeSubscriptions.forEach(Subscription::close);
        if (aeron != null) aeron.close();
    }
}
