package com.quantlink.fin.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SimExchange {
    /**
     * How an order meets the book.
     * DEPTH: against the quoted levels, at their prices, using up their lots (the default).
     * CROSS: in full, at the order's own price, once it reaches the opposite best price; lots are
     * ignored. The rule the vol_reversion replay uses, for a venue fed by real quotes whose depth
     * it cannot consume.
     */
    public enum MatchRule { DEPTH, CROSS }

    public record SimPosition(String instrumentId, int netQty, double avgPrice,
                              int todayLong, int todayShort,
                              int yesterdayLong, int yesterdayShort) {
    }

    public record SimAccount(double cash, double fees, double realisedPnl) {
    }

    public record OpenOrder(SimOrderRequest request, int remaining, int filled,
                            double filledAmount) {
        public OpenOrder(SimOrderRequest request, int remaining) {
            this(request, remaining, request.qty() - remaining, 0.0);
        }
    }

    public record SimResult(SimOrderUpdate update, List<SimFill> fills) {
        public SimResult {
            fills = List.copyOf(fills);
        }
    }

    private static final class Book {
        double[] bidPrices = new double[0];
        int[] bidQtys = new int[0];
        double[] askPrices = new double[0];
        int[] askQtys = new int[0];

        void update(SimMarketData data) {
            bidPrices = data.bidPrices().clone();
            bidQtys = data.bidQtys().clone();
            askPrices = data.askPrices().clone();
            askQtys = data.askQtys().clone();
        }
    }

    private static final class PositionState {
        int netQty;
        double avgPrice;
        double realisedPnl;
        int todayLong;
        int todayShort;
        int yesterdayLong;
        int yesterdayShort;
    }

    private static final class RestingOrder {
        final SimOrderRequest request;
        final int remaining;
        final int filled;
        final double filledAmount;

        RestingOrder(SimOrderRequest request, int remaining) {
            this(request, remaining, request.qty() - remaining, 0.0);
        }

        RestingOrder(SimOrderRequest request, int remaining, int filled, double filledAmount) {
            this.request = request;
            this.remaining = remaining;
            this.filled = filled;
            this.filledAmount = filledAmount;
        }
    }

    private final Map<String, Book> books = new HashMap<>();
    private final Map<String, PositionState> positions = new HashMap<>();
    private final Map<Long, RestingOrder> resting = new LinkedHashMap<>();
    private final double feeRate;
    private final MatchRule rule;
    private double cash;
    private double fees;

    public SimExchange(double initialCash, double feeRate) {
        this(initialCash, feeRate, MatchRule.DEPTH);
    }

    public SimExchange(double initialCash, double feeRate, MatchRule rule) {
        this.cash = initialCash;
        this.feeRate = feeRate;
        this.rule = rule;
    }

    /** CROSS: the whole {@code qty} at the order's price when it reaches the opposite best; null otherwise. */
    private static SimFill crossFill(SimOrderRequest request, Book book, int qty, long timestampNanos) {
        boolean buy = request.side() == SimSide.BUY;
        double[] prices = buy ? book.askPrices : book.bidPrices;
        int[] qtys = buy ? book.askQtys : book.bidQtys;
        if (prices.length == 0 || !(prices[0] > 0) || qtys[0] <= 0) return null;
        double best = prices[0];
        boolean crossed = request.market() || (buy ? request.price() >= best : request.price() <= best);
        if (!crossed) return null;
        double price = request.market() ? best : request.price();
        return new SimFill(request.clientOrderId(), request.instrumentId(), request.side(), price, qty,
            timestampNanos, request.requestId(), request.strategyKey());
    }

    public synchronized List<SimResult> updateMarketData(SimMarketData data) {
        books.computeIfAbsent(data.instrumentId(), ignored -> new Book()).update(data);
        return matchResting(data.instrumentId());
    }

    /**
     * Re-match resting DAY orders whenever the market book updates. The simple
     * rule is: BUY crosses ask and SELL crosses bid; fill the crossed quantity.
     */
    private List<SimResult> matchResting(String instrumentId) {
        Book book = books.get(instrumentId);
        if (book == null || resting.isEmpty()) {
            return List.of();
        }
        List<SimResult> results = new ArrayList<>();
        long timestamp = System.currentTimeMillis() * 1_000_000L;
        List<Map.Entry<Long, RestingOrder>> queue = new ArrayList<>(resting.entrySet());
        queue.sort((left, right) -> {
            RestingOrder a = left.getValue();
            RestingOrder b = right.getValue();
            if (a.request.instrumentId().equals(instrumentId)
                != b.request.instrumentId().equals(instrumentId)) {
                return a.request.instrumentId().equals(instrumentId) ? -1 : 1;
            }
            if (a.request.side() != b.request.side()) {
                return a.request.side() == SimSide.BUY ? -1 : 1;
            }
            if (a.request.market() != b.request.market()) {
                return a.request.market() ? -1 : 1;
            }
            int price = a.request.side() == SimSide.BUY
                ? Double.compare(b.request.price(), a.request.price())
                : Double.compare(a.request.price(), b.request.price());
            return price != 0 ? price : Long.compare(a.request.clientOrderId(), b.request.clientOrderId());
        });
        for (Map.Entry<Long, RestingOrder> entry : queue) {
            RestingOrder order = entry.getValue();
            if (!order.request.instrumentId().equals(instrumentId)) {
                continue;
            }
            if (!closeAllowed(order.request)) {
                resting.remove(entry.getKey());
                results.add(new SimResult(new SimOrderUpdate(order.request.clientOrderId(),
                    instrumentId, order.request.side(), SimOrderStatus.REJECTED,
                    order.filled, order.remaining, 0.0, "CLOSE exceeds position",
                    order.request.requestId(), order.request.strategyKey()), List.of()));
                continue;
            }
            List<SimFill> fills = new ArrayList<>();
            int remaining = order.remaining;
            if (rule == MatchRule.CROSS) {
                SimFill fill = crossFill(order.request, book, remaining, timestamp);
                if (fill != null) {
                    fills.add(fill);
                    remaining = 0;
                }
            } else if (order.request.side() == SimSide.BUY) {
                for (int i = 0; i < book.askPrices.length && remaining > 0; i++) {
                    double price = book.askPrices[i];
                    if (book.askQtys[i] <= 0 || (!order.request.market() && order.request.price() < price)) {
                        continue;
                    }
                    int qty = Math.min(remaining, book.askQtys[i]);
                    book.askQtys[i] -= qty;
                    remaining -= qty;
                    fills.add(new SimFill(order.request.clientOrderId(), instrumentId,
                        order.request.side(), price, qty, timestamp,
                        order.request.requestId(), order.request.strategyKey()));
                }
            } else {
                for (int i = 0; i < book.bidPrices.length && remaining > 0; i++) {
                    double price = book.bidPrices[i];
                    if (book.bidQtys[i] <= 0 || (!order.request.market() && order.request.price() > price)) {
                        continue;
                    }
                    int qty = Math.min(remaining, book.bidQtys[i]);
                    book.bidQtys[i] -= qty;
                    remaining -= qty;
                    fills.add(new SimFill(order.request.clientOrderId(), instrumentId,
                        order.request.side(), price, qty, timestamp,
                        order.request.requestId(), order.request.strategyKey()));
                }
            }
            if (fills.isEmpty()) {
                continue;
            }
            double fillAmount = fills.stream().mapToDouble(f -> f.price() * f.qty()).sum();
            int cumulativeFilled = order.request.qty() - remaining;
            double cumulativeAmount = order.filledAmount + fillAmount;
            for (SimFill fill : fills) {
                applyFill(instrumentId, fill, order.request.offset());
            }
            double avgPrice = cumulativeFilled == 0 ? 0 : cumulativeAmount / cumulativeFilled;
            if (remaining == 0) {
                resting.remove(entry.getKey());
            } else {
                resting.put(entry.getKey(), new RestingOrder(order.request, remaining,
                    cumulativeFilled, cumulativeAmount));
            }
            results.add(new SimResult(new SimOrderUpdate(order.request.clientOrderId(), instrumentId,
                order.request.side(),
                remaining == 0 ? SimOrderStatus.FILLED : SimOrderStatus.PARTIAL,
                cumulativeFilled, remaining, avgPrice, "", order.request.requestId(),
                order.request.strategyKey()), fills));
        }
        return results;
    }

    public SimOrderUpdate submit(SimOrderRequest request, long timestampNanos) {
        return submitOrder(request, timestampNanos).update();
    }

    public synchronized SimResult submitOrder(SimOrderRequest request, long timestampNanos) {
        Book book = books.getOrDefault(request.instrumentId(), new Book());
        if (!closeAllowed(request)) {
            SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(),
                request.instrumentId(), request.side(), SimOrderStatus.REJECTED,
                0, request.qty(), 0.0, "CLOSE exceeds position",
                request.requestId(), request.strategyKey());
            return new SimResult(rejected, List.of());
        }
        if (rule == MatchRule.DEPTH && request.timeInForce() == SimTimeInForce.FOK
            && availableQty(book, request) < request.qty()) {
            SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(), request.instrumentId(),
                request.side(), SimOrderStatus.CANCELED, 0, request.qty(), 0.0,
                "FOK not fully fillable", request.requestId(), request.strategyKey());
            return new SimResult(rejected, List.of());
        }

        List<SimFill> fills = new ArrayList<>();
        int remaining = request.qty();

        if (rule == MatchRule.CROSS) {
            SimFill fill = crossFill(request, book, remaining, timestampNanos);
            if (fill != null) {
                fills.add(fill);
                remaining = 0;
            }
        } else if (request.side() == SimSide.BUY) {
            for (int i = 0; i < book.askPrices.length && remaining > 0; i++) {
                double price = book.askPrices[i];
                if (book.askQtys[i] <= 0) {
                    continue;
                }
                if (!request.market() && request.price() < price) {
                    break;
                }
                int qty = Math.min(remaining, book.askQtys[i]);
                book.askQtys[i] -= qty;
                remaining -= qty;
                fills.add(new SimFill(request.clientOrderId(), request.instrumentId(),
                    request.side(), price, qty, timestampNanos,
                    request.requestId(), request.strategyKey()));
            }
        } else {
            for (int i = 0; i < book.bidPrices.length && remaining > 0; i++) {
                double price = book.bidPrices[i];
                if (book.bidQtys[i] <= 0) {
                    continue;
                }
                if (!request.market() && request.price() > price) {
                    break;
                }
                int qty = Math.min(remaining, book.bidQtys[i]);
                book.bidQtys[i] -= qty;
                remaining -= qty;
                fills.add(new SimFill(request.clientOrderId(), request.instrumentId(),
                    request.side(), price, qty, timestampNanos,
                    request.requestId(), request.strategyKey()));
            }
        }

        int filled = request.qty() - remaining;
        double avgPrice = fills.stream().mapToDouble(f -> f.price() * f.qty()).sum()
            / Math.max(filled, 1);
        for (SimFill fill : fills) {
            applyFill(request.instrumentId(), fill, request.offset());
        }

        SimOrderStatus status;
        String reason = "";
        if (remaining == 0) {
            status = SimOrderStatus.FILLED;
        } else if (request.timeInForce() == SimTimeInForce.FOK) {
            status = SimOrderStatus.CANCELED;
            reason = "FOK not fully filled";
        } else if (request.timeInForce() == SimTimeInForce.DAY) {
            status = filled > 0 ? SimOrderStatus.PARTIAL : SimOrderStatus.OPEN;
            double initialAmount = fills.stream().mapToDouble(f -> f.price() * f.qty()).sum();
            resting.put(request.clientOrderId(), new RestingOrder(request, remaining,
                filled, initialAmount));
        } else {
            status = filled > 0 ? SimOrderStatus.PARTIAL : SimOrderStatus.CANCELED;
            reason = request.timeInForce() + " remainder canceled";
        }
        SimOrderUpdate update = new SimOrderUpdate(request.clientOrderId(), request.instrumentId(),
            request.side(), status, filled, remaining, avgPrice, reason,
            request.requestId(), request.strategyKey());
        return new SimResult(update, fills);
    }

    private static int availableQty(Book book, SimOrderRequest request) {
        int available = 0;
        if (request.side() == SimSide.BUY) {
            for (int i = 0; i < book.askPrices.length; i++) {
                if (book.askQtys[i] > 0 && (request.market() || request.price() >= book.askPrices[i])) {
                    available += book.askQtys[i];
                }
            }
        } else {
            for (int i = 0; i < book.bidPrices.length; i++) {
                if (book.bidQtys[i] > 0 && (request.market() || request.price() <= book.bidPrices[i])) {
                    available += book.bidQtys[i];
                }
            }
        }
        return available;
    }

    public synchronized SimOrderUpdate cancel(long clientOrderId) {
        RestingOrder order = resting.remove(clientOrderId);
        if (order == null) {
            return new SimOrderUpdate(clientOrderId, "", SimSide.BUY,
                SimOrderStatus.REJECTED, 0, 0, 0.0, "unknown order");
        }
        double avg = order.filled == 0 ? 0 : order.filledAmount / order.filled;
        return new SimOrderUpdate(clientOrderId, order.request.instrumentId(), order.request.side(),
            SimOrderStatus.CANCELED, order.filled, order.remaining, avg, "canceled",
            order.request.requestId(), order.request.strategyKey());
    }

    public SimPosition position(String instrumentId) {
        PositionState p = positions.get(instrumentId);
        if (p == null) {
            return new SimPosition(instrumentId, 0, 0.0, 0, 0, 0, 0);
        }
        return new SimPosition(instrumentId, p.netQty, p.avgPrice,
            p.todayLong, p.todayShort, p.yesterdayLong, p.yesterdayShort);
    }

    public synchronized void seedAccount(double cash, double fees) {
        this.cash = cash;
        this.fees = fees;
    }

    public synchronized void seedPosition(String instrumentId, int netQty, double avgPrice) {
        seedPosition(instrumentId, netQty, avgPrice, 0.0);
    }

    public synchronized void seedPosition(String instrumentId, int netQty,
                                          double avgPrice, double realisedPnl) {
        seedPosition(instrumentId, netQty, avgPrice, realisedPnl,
            Math.max(0, netQty), Math.max(0, -netQty), 0, 0);
    }

    public synchronized void seedPosition(String instrumentId, int netQty,
                                          double avgPrice, double realisedPnl,
                                          int todayLong, int todayShort,
                                          int yesterdayLong, int yesterdayShort) {
        PositionState state = positions.computeIfAbsent(instrumentId, ignored -> new PositionState());
        state.netQty = netQty;
        state.avgPrice = avgPrice;
        state.realisedPnl = realisedPnl;
        state.todayLong = todayLong;
        state.todayShort = todayShort;
        state.yesterdayLong = yesterdayLong;
        state.yesterdayShort = yesterdayShort;
    }

    public synchronized void seedOrder(SimOrderRequest request, int remaining) {
        seedOrder(request, remaining, request == null ? 0 : request.qty() - remaining, 0.0);
    }

    public synchronized void seedOrder(SimOrderRequest request, int remaining,
                                       int filled, double filledAmount) {
        if (request != null && remaining > 0) {
            resting.put(request.clientOrderId(), new RestingOrder(request, remaining,
                filled, filledAmount));
        }
    }

    public synchronized List<OpenOrder> openOrders() {
        return resting.values().stream()
            .map(order -> new OpenOrder(order.request, order.remaining,
                order.filled, order.filledAmount))
            .toList();
    }

    public synchronized double markPrice(String instrumentId) {
        Book book = books.get(instrumentId);
        if (book == null || book.bidPrices.length == 0 || book.askPrices.length == 0) return 0;
        double bid = book.bidPrices[0];
        double ask = book.askPrices[0];
        return bid > 0 && ask > 0 ? (bid + ask) / 2 : 0;
    }

    public synchronized double cash() {
        return cash;
    }

    public synchronized double fees() {
        return fees;
    }

    public synchronized double realisedPnl(String instrumentId) {
        PositionState state = positions.get(instrumentId);
        return state == null ? 0.0 : state.realisedPnl;
    }

    public synchronized List<SimPosition> positionsSnapshot() {
        List<SimPosition> out = new ArrayList<>();
        positions.forEach((instrument, position) ->
            out.add(new SimPosition(instrument, position.netQty, position.avgPrice,
                position.todayLong, position.todayShort,
                position.yesterdayLong, position.yesterdayShort)));
        return out;
    }

    public SimAccount account() {
        double realised = positions.values().stream().mapToDouble(p -> p.realisedPnl).sum();
        return new SimAccount(cash, fees, realised);
    }

    private boolean closeAllowed(SimOrderRequest request) {
        if (request.offset() == null || "OPEN".equalsIgnoreCase(request.offset())) {
            return true;
        }
        PositionState p = positions.get(request.instrumentId());
        if (p == null) return false;
        boolean buy = request.side() == SimSide.BUY;
        if ("CLOSE_TODAY".equalsIgnoreCase(request.offset())) {
            int closeable = buy ? p.todayShort : p.todayLong;
            return closeable >= request.qty();
        }
        if ("CLOSE_YESTERDAY".equalsIgnoreCase(request.offset())) {
            int closeable = buy ? p.yesterdayShort : p.yesterdayLong;
            return closeable >= request.qty();
        }
        int net = p.netQty;
        return buy ? net < 0 && -net >= request.qty() : net > 0 && net >= request.qty();
    }

    private void applyFill(String instrumentId, SimFill fill, String offset) {
        PositionState p = positions.computeIfAbsent(instrumentId, ignored -> new PositionState());
        double notional = fill.price() * fill.qty();
        double fee = Math.abs(notional) * feeRate;
        fees += fee;
        if (offset != null && !"OPEN".equalsIgnoreCase(offset)) {
            // Closing orders are reduce-only. Validation happens before matching;
            // this branch never reverses the position. Return the close notional
            // to cash and pay its fee; otherwise equity drops by the open notional.
            int qty = fill.qty();
            if (fill.side() == SimSide.BUY) {
                // Buying reduces a short position.
                cash -= notional + fee;
                p.realisedPnl += (p.avgPrice - fill.price()) * qty;
                closeBucket(p, true, offset, qty);
            } else {
                // Selling reduces a long position.
                cash += notional - fee;
                p.realisedPnl += (fill.price() - p.avgPrice) * qty;
                closeBucket(p, false, offset, qty);
            }
            p.netQty = p.todayLong + p.yesterdayLong - p.todayShort - p.yesterdayShort;
            if (p.netQty == 0) p.avgPrice = 0;
            return;
        }
        if (fill.side() == SimSide.BUY) {
            p.todayLong += fill.qty();
            cash -= notional + fee;
            if (p.netQty >= 0) {
                p.avgPrice = (p.avgPrice * p.netQty + notional) / (p.netQty + fill.qty());
            } else {
                int closed = Math.min(fill.qty(), -p.netQty);
                p.realisedPnl += (p.avgPrice - fill.price()) * closed;
                if (fill.qty() > closed) {
                    p.avgPrice = fill.price();
                }
            }
            p.netQty += fill.qty();
        } else {
            p.todayShort += fill.qty();
            cash += notional - fee;
            if (p.netQty <= 0) {
                p.avgPrice = (p.avgPrice * -p.netQty + notional) / (-p.netQty + fill.qty());
            } else {
                int closed = Math.min(fill.qty(), p.netQty);
                p.realisedPnl += (fill.price() - p.avgPrice) * closed;
                if (fill.qty() > closed) {
                    p.avgPrice = fill.price();
                }
            }
            p.netQty -= fill.qty();
        }
    }

    private static void closeBucket(PositionState p, boolean closingShort, String offset, int qty) {
        boolean today = "CLOSE_TODAY".equalsIgnoreCase(offset);
        boolean yesterday = "CLOSE_YESTERDAY".equalsIgnoreCase(offset);
        int remaining = qty;
        if (closingShort) {
            if (today || (!yesterday && p.todayShort > 0)) {
                int closed = Math.min(remaining, p.todayShort);
                p.todayShort -= closed;
                remaining -= closed;
            }
            if (remaining > 0) p.yesterdayShort = Math.max(0, p.yesterdayShort - remaining);
        } else {
            if (today || (!yesterday && p.todayLong > 0)) {
                int closed = Math.min(remaining, p.todayLong);
                p.todayLong -= closed;
                remaining -= closed;
            }
            if (remaining > 0) p.yesterdayLong = Math.max(0, p.yesterdayLong - remaining);
        }
    }
}
