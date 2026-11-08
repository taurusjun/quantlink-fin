package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.ledger.LedgerService;
import com.quantlink.fin.control.market.StrategyPositionService;
import com.quantlink.fin.control.telemetry.TelemetryService;
import com.quantlink.fin.telemetry.TelemetryEvent;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.OrderRequestDecoder;
import com.quantlink.fin.sbe.OrderUpdateDecoder;
import com.quantlink.fin.sbe.TradeDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Consumes ORS/CTP adapter order updates and trades and writes them back to
 * the control-plane database. This keeps the CTP venue visible in the UI.
 */
@Component
public class AeronOrderUpdateConsumer {
    private final AeronOrderMapper orders;
    private final AuditMapper auditMapper;
    private final StrategyPositionService strategyPositions;
    private final LedgerService ledger;
    private final TelemetryService telemetry;
    private final MarketDataBroadcaster broadcaster;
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
    private volatile long lastCheckpointMs;

    private record PendingUpdate(String status, int filledQty, String reason,
                                 String requestId, long eventTimestamp) {
    }

    private record PendingTrade(String tradeId, long clientOrderId, String instrumentId,
                                String side, double price, int qty, String requestId) {
    }

    private final Map<Long, PendingUpdate> pendingUpdates = new ConcurrentHashMap<>();
    private final Map<Long, ConcurrentLinkedQueue<PendingTrade>> pendingTrades =
        new ConcurrentHashMap<>();

    public AeronOrderUpdateConsumer(AeronOrderMapper orders,
                                    AuditMapper auditMapper,
                                    StrategyPositionService strategyPositions,
                                    LedgerService ledger,
                                    TelemetryService telemetry,
                                    MarketDataBroadcaster broadcaster,
                                    @Value("${qf.aeron.enabled:false}") boolean enabled,
                                    @Value("${qf.aeron.dir:}") String aeronDir) {
        this.orders = orders;
        this.auditMapper = auditMapper;
        this.strategyPositions = strategyPositions;
        this.ledger = ledger;
        this.telemetry = telemetry;
        this.broadcaster = broadcaster;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) {
                context.aeronDirectoryName(aeronDir);
            }
            aeron = Aeron.connect(context);
            updates = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
            trades = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
            updateSubscriptions.add(updates);
            tradeSubscriptions.add(trades);
            orderSubscriptions.add(aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.ORDER_REQUEST));
            orders.listActiveOrderStreams().forEach(stream -> {
                if (stream > 0 && stream != AeronStreams.ORDER_REQUEST) {
                    orderSubscriptions.add(aeron.addSubscription(AeronStreams.CHANNEL, stream));
                }
            });
            orders.listActiveStreams().forEach(row -> {
                int updateStream = ((Number) row.get("update_stream")).intValue();
                int tradeStream = ((Number) row.get("trade_stream")).intValue();
                if (updateStream > 0 && updateStream != AeronStreams.ORDER_UPDATE) {
                    updateSubscriptions.add(aeron.addSubscription(AeronStreams.CHANNEL, updateStream));
                }
                if (tradeStream > 0 && tradeStream != AeronStreams.TRADE) {
                    tradeSubscriptions.add(aeron.addSubscription(AeronStreams.CHANNEL, tradeStream));
                }
            });
            running = true;
            worker = new Thread(this::run, "qf-order-updates");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            for (Subscription orderSubscription : orderSubscriptions) {
                orderSubscription.poll((buffer, offset, length, header) -> {
                    try {
                        OrderRequestDecoder decoder = new OrderRequestDecoder()
                            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                        applyOrderRequest(decoder);
                    } catch (RuntimeException ex) {
                        System.err.println("[order-request] failed: " + ex.getMessage());
                        ex.printStackTrace(System.err);
                    }
                }, 10);
            }
            for (Subscription update : updateSubscriptions) {
            update.poll((buffer, offset, length, header) -> {
                try {
                    OrderUpdateDecoder decoder = new OrderUpdateDecoder()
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
                    int updated = orders.applyOrderUpdate(status, decoder.filledQty(), reason,
                        decoder.clientOrderId(), decoder.requestId(), decoder.timestamp());
                    if (updated == 0) {
                        pendingUpdates.put(decoder.clientOrderId(),
                            new PendingUpdate(status, decoder.filledQty(), reason,
                                decoder.requestId(), decoder.timestamp()));
                    }
                    emitOrder(decoder.clientOrderId(), status, reason);
                    broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"order-update\"}");
                } catch (RuntimeException ex) {
                    System.err.println("[order-update] failed: " + ex.getMessage());
                    ex.printStackTrace(System.err);
                }
            }, 10);
            }
            for (Subscription tradeSubscription : tradeSubscriptions) {
            tradeSubscription.poll((buffer, offset, length, header) -> {
                try {
                    TradeDecoder decoder = new TradeDecoder()
                        .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                    applyTrade(decoder.tradeId(), decoder.clientOrderId(),
                        decoder.instrumentId(), decoder.side() == com.quantlink.fin.sbe.Side.BUY
                            ? "B" : "S",
                        decoder.price(), decoder.qty(), decoder.requestId());
                } catch (RuntimeException ex) {
                    System.err.println("[trade] failed: " + ex.getMessage());
                    ex.printStackTrace(System.err);
                }
            }, 10);
            }
            checkpoint();
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void checkpoint() {
        long now = System.currentTimeMillis();
        if (now - lastCheckpointMs < 1_000) return;
        lastCheckpointMs = now;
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

    private void recordPosition(Subscription subscription) {
        try {
            if (subscription.imageCount() == 0) return;
            long position = subscription.imageAtIndex(0).position();
            if (position > 0) {
                orders.upsertConsumerPosition("control-plane",
                    subscription.streamId(), position);
            }
        } catch (Exception ex) {
            System.err.println("[aeron] checkpoint failed: " + ex.getMessage());
        }
    }

    private void applyOrderRequest(OrderRequestDecoder request) {
        long clientOrderId = request.clientOrderId();
        if (orders.findOrder(clientOrderId) != null) {
            replayPending(clientOrderId);
            return;
        }
        String accountId = request.accountId();
        Map<String, Object> route = orders.findRunningRoute(accountId);
        if (route == null) {
            System.err.println("[order-request] no RUNNING ORS for account " + accountId
                + " clientOrderId=" + clientOrderId);
            return;
        }
        String strategyKey = request.strategyKey();
        String strategyId = strategyKey == null || strategyKey.isBlank() ? null : strategyKey;
        String side = request.side() == com.quantlink.fin.sbe.Side.BUY ? "B" : "S";
        String offset = switch (request.offsetFlag()) {
            case CLOSE -> "CLOSE";
            case CLOSE_TODAY -> "CLOSE_TODAY";
            case CLOSE_YESTERDAY -> "CLOSE_YESTERDAY";
            default -> "OPEN";
        };
        String venue = route.get("venue_id") == null ? "SIM" : String.valueOf(route.get("venue_id"));
        String orsId = route.get("route_id") == null ? null : String.valueOf(route.get("route_id"));
        int inserted = orders.insertOrderFromAeron(clientOrderId, request.requestId(), strategyId,
            accountId, request.instrumentId(), side, offset, request.price(), request.qty(),
            venue, orsId);
        if (inserted > 0 && request.requestId() != null && !request.requestId().isBlank()) {
            auditMapper.insertWithRequest("runtime-runner", "STRATEGY_ORDER",
                strategyId == null ? "" : strategyId, "{}", request.requestId());
        }
        replayPending(clientOrderId);
        emitOrder(clientOrderId, "NEW", "");
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"order-request\"}");
    }

    private double feeFor(String accountId, String instrumentId, String side,
                          double price, int qty) {
        Map<String, Object> fee = orders.findFee(accountId, instrumentId);
        if (fee == null) return 0;
        double money = number(fee.get("B".equals(side) ? "fee_money_buy" : "fee_money_sell"), 0);
        double volume = number(fee.get("B".equals(side) ? "fee_volume_buy" : "fee_volume_sell"), 0);
        double multiplier = number(fee.get("multiplier"), 1);
        return Math.abs(money + volume * price * multiplier) * qty;
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    private void emitOrder(long clientOrderId, String status, String reason) {
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) return;
        String side = String.valueOf(order.get("side"));
        String instrument = String.valueOf(order.get("instrument_id"));
        telemetry.write(new TelemetryEvent.OrderEvent(java.time.Instant.now(), clientOrderId,
            String.valueOf(order.get("account_id")), instrument, side, "LIMIT", status,
            ((Number) order.getOrDefault("price", 0)).doubleValue(),
            ((Number) order.getOrDefault("qty", 0)).intValue(),
            0, reason == null ? "" : reason, "aeron"));
    }

    private void replayPending(long clientOrderId) {
        PendingUpdate update = pendingUpdates.remove(clientOrderId);
        if (update != null) {
            orders.applyOrderUpdate(update.status(), update.filledQty(), update.reason(),
                clientOrderId, update.requestId(), update.eventTimestamp());
        }
        ConcurrentLinkedQueue<PendingTrade> trades = pendingTrades.remove(clientOrderId);
        if (trades != null) {
            PendingTrade trade;
            while ((trade = trades.poll()) != null) {
                applyTrade(trade.tradeId(), trade.clientOrderId(), trade.instrumentId(),
                    trade.side(), trade.price(), trade.qty(), trade.requestId());
            }
        }
    }

    private double realizedPnl(String accountId, String instrumentId, String side,
                               int qty, double price) {
        Map<String, Object> position = orders.findPosition(accountId, instrumentId);
        if (position == null) return 0;
        int longQty = ((Number) position.get("long_qty")).intValue();
        int shortQty = ((Number) position.get("short_qty")).intValue();
        double avg = ((Number) position.get("avg_price")).doubleValue();
        int closed = "B".equals(side) ? Math.min(qty, shortQty) : Math.min(qty, longQty);
        if (closed <= 0 || avg <= 0) return 0;
        Double multiplier = orders.findMultiplier(instrumentId);
        double mult = multiplier == null || multiplier <= 0 ? 1 : multiplier;
        return ("B".equals(side) ? avg - price : price - avg) * closed * mult;
    }

    private void applyTrade(String tradeId, long clientOrderId, String tradeInstrument,
                            String tradeSide, double tradePrice, int tradeQty,
                            String tradeRequestId) {
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) {
            ConcurrentLinkedQueue<PendingTrade> pending =
                pendingTrades.computeIfAbsent(clientOrderId, ignored -> new ConcurrentLinkedQueue<>());
            if (pending.size() < 1000) {
                pending.add(new PendingTrade(tradeId, clientOrderId, tradeInstrument,
                    tradeSide, tradePrice, tradeQty, tradeRequestId));
            }
            return;
        }
        String accountId = String.valueOf(order.get("account_id"));
        String instrumentId = String.valueOf(order.get("instrument_id"));
        String side = String.valueOf(order.get("side"));
        String offset = String.valueOf(order.get("offset_flag"));
        String strategyId = order.get("strategy_id") == null ? null
            : String.valueOf(order.get("strategy_id"));
        int qty = tradeQty;
        double fee = feeFor(accountId, instrumentId, side, tradePrice, qty);
        int inserted = orders.insertTradeIfAbsent(
            tradeId, clientOrderId, instrumentId, side, tradePrice, qty, fee,
            tradeRequestId);
        if (inserted == 0) {
            // Replayed Aeron message: the trade is already in the ledger.
            // Do not apply it to the position a second time.
            return;
        }
        double realized = realizedPnl(accountId, instrumentId, side, qty, tradePrice);
        ledger.recordFee(accountId, tradeId, fee);
        ledger.recordRealizedPnl(accountId, tradeId, realized);
        if (strategyId != null && !strategyId.isBlank()) {
            strategyPositions.applyFill(strategyId, accountId, instrumentId,
                side, offset, qty, tradePrice);
        }
        telemetry.write(new TelemetryEvent.TradeEvent(java.time.Instant.now(), tradeId,
            clientOrderId, instrumentId, side, tradePrice, qty, "aeron"));
        Map<String, Object> position = orders.findPosition(accountId, instrumentId);
        int longQty = position == null ? 0 : ((Number) position.get("long_qty")).intValue();
        int shortQty = position == null ? 0 : ((Number) position.get("short_qty")).intValue();
        int todayLong = position == null ? 0 : ((Number) position.get("today_long")).intValue();
        int todayShort = position == null ? 0 : ((Number) position.get("today_short")).intValue();
        int yesterdayLong = position == null ? 0 : ((Number) position.get("yesterday_long")).intValue();
        int yesterdayShort = position == null ? 0 : ((Number) position.get("yesterday_short")).intValue();
        double avg = position == null ? 0 : ((Number) position.get("avg_price")).doubleValue();
        if ("B".equals(side)) {
            int closed = Math.min(qty, shortQty);
            shortQty -= closed;
            int opened = qty - closed;
            if (opened > 0) {
                avg = longQty == 0 ? tradePrice
                    : (avg * longQty + tradePrice * opened) / (longQty + opened);
                longQty += opened;
            }
        } else {
            int closed = Math.min(qty, longQty);
            longQty -= closed;
            int opened = qty - closed;
            if (opened > 0) {
                avg = shortQty == 0 ? tradePrice
                    : (avg * shortQty + tradePrice * opened) / (shortQty + opened);
                shortQty += opened;
            }
        }
        int remaining = qty;
        if ("B".equals(side)) {
            if ("OPEN".equals(offset)) {
                todayLong += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayShort = Math.max(0, todayShort - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayShort = Math.max(0, yesterdayShort - qty);
            } else {
                int closeToday = Math.min(remaining, todayShort);
                todayShort -= closeToday;
                remaining -= closeToday;
                yesterdayShort = Math.max(0, yesterdayShort - remaining);
            }
        } else {
            if ("OPEN".equals(offset)) {
                todayShort += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayLong = Math.max(0, todayLong - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayLong = Math.max(0, yesterdayLong - qty);
            } else {
                int closeToday = Math.min(remaining, todayLong);
                todayLong -= closeToday;
                remaining -= closeToday;
                yesterdayLong = Math.max(0, yesterdayLong - remaining);
            }
        }
        longQty = todayLong + yesterdayLong;
        shortQty = todayShort + yesterdayShort;
        orders.upsertPosition(accountId, instrumentId, longQty, shortQty,
            todayLong, todayShort, yesterdayLong, yesterdayShort, avg);
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"trade\"}");
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
        orderSubscriptions.forEach(Subscription::close);
        updateSubscriptions.forEach(Subscription::close);
        tradeSubscriptions.forEach(Subscription::close);
        if (aeron != null) aeron.close();
    }
}
