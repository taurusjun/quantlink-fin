package com.quantlink.fin.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SimExchange {
    public record SimPosition(String instrumentId, int netQty, double avgPrice) {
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
    private double cash;
    private double fees;

    public SimExchange(double initialCash, double feeRate) {
        this.cash = initialCash;
        this.feeRate = feeRate;
    }

    public List<SimResult> updateMarketData(SimMarketData data) {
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
        long timestamp = System.nanoTime();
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
            if (order.request.side() == SimSide.BUY) {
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

    public SimResult submitOrder(SimOrderRequest request, long timestampNanos) {
        Book book = books.getOrDefault(request.instrumentId(), new Book());
        if (!closeAllowed(request)) {
            SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(),
                request.instrumentId(), request.side(), SimOrderStatus.REJECTED,
                0, request.qty(), 0.0, "CLOSE exceeds position",
                request.requestId(), request.strategyKey());
            return new SimResult(rejected, List.of());
        }
        if (request.timeInForce() == SimTimeInForce.FOK
            && availableQty(book, request) < request.qty()) {
            SimOrderUpdate rejected = new SimOrderUpdate(request.clientOrderId(), request.instrumentId(),
                request.side(), SimOrderStatus.CANCELED, 0, request.qty(), 0.0,
                "FOK not fully fillable", request.requestId(), request.strategyKey());
            return new SimResult(rejected, List.of());
        }

        List<SimFill> fills = new ArrayList<>();
        int remaining = request.qty();

        if (request.side() == SimSide.BUY) {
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

    public SimOrderUpdate cancel(long clientOrderId) {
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
            return new SimPosition(instrumentId, 0, 0.0);
        }
        return new SimPosition(instrumentId, p.netQty, p.avgPrice);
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
        PositionState state = positions.computeIfAbsent(instrumentId, ignored -> new PositionState());
        state.netQty = netQty;
        state.avgPrice = avgPrice;
        state.realisedPnl = realisedPnl;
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
            out.add(new SimPosition(instrument, position.netQty, position.avgPrice)));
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
        int net = p == null ? 0 : p.netQty;
        return request.side() == SimSide.BUY ? net < 0 && -net >= request.qty()
            : net > 0 && net >= request.qty();
    }

    private void applyFill(String instrumentId, SimFill fill, String offset) {
        PositionState p = positions.computeIfAbsent(instrumentId, ignored -> new PositionState());
        double notional = fill.price() * fill.qty();
        double fee = Math.abs(notional) * feeRate;
        fees += fee;
        if (offset != null && !"OPEN".equalsIgnoreCase(offset)) {
            // Closing orders are reduce-only. Validation happens before matching;
            // this branch never reverses the position.
            if (fill.side() == SimSide.BUY) {
                p.realisedPnl += (p.avgPrice - fill.price()) * fill.qty();
                p.netQty += fill.qty();
            } else {
                p.realisedPnl += (fill.price() - p.avgPrice) * fill.qty();
                p.netQty -= fill.qty();
            }
            if (p.netQty == 0) p.avgPrice = 0;
            return;
        }
        if (fill.side() == SimSide.BUY) {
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
}
