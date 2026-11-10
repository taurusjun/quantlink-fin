package com.quantlink.fin.runtime.portfolio;

import com.quantlink.fin.runtime.order.Side;

import java.util.HashMap;
import java.util.Map;

public final class Portfolio {
    public record Position(String instrumentId, int netQty, double avgPrice) {
    }

    private static final class State {
        int netQty;
        double avgPrice;
    }

    private final Map<String, State> positions = new HashMap<>();
    private final Map<String, Double> lastPrices = new HashMap<>();
    private final Map<String, Double> multipliers = new HashMap<>();
    private double cash;
    private double cashFlow;
    private double realized;
    private double fees;

    public Portfolio(double initialCash) {
        this.cash = initialCash;
    }

    public void applyFill(String instrumentId, Side side, double price, int qty, double fee) {
        State state = positions.computeIfAbsent(instrumentId, ignored -> new State());
        double multiplier = multipliers.getOrDefault(instrumentId, 1.0);
        int oldQty = state.netQty;
        double oldAvg = state.avgPrice;
        double notional = price * qty;
        if (side == Side.BUY) {
            if (oldQty < 0) {
                int closed = Math.min(qty, -oldQty);
                realized += (oldAvg - price) * closed * multiplier;
            }
            if (oldQty >= 0) {
                state.avgPrice = (oldAvg * oldQty + notional) / (oldQty + qty);
            } else if (qty > -oldQty) {
                state.avgPrice = price;
            }
            state.netQty = oldQty + qty;
            cash -= notional + fee;
            cashFlow -= notional;
        } else {
            if (oldQty > 0) {
                int closed = Math.min(qty, oldQty);
                realized += (price - oldAvg) * closed * multiplier;
            }
            if (oldQty <= 0) {
                state.avgPrice = (oldAvg * -oldQty + notional) / (-oldQty + qty);
            } else if (qty > oldQty) {
                state.avgPrice = price;
            }
            state.netQty = oldQty - qty;
            cash += notional - fee;
            cashFlow += notional;
        }
        fees += fee;
    }

    public void setMultiplier(String instrumentId, double multiplier) {
        multipliers.put(instrumentId, multiplier > 0 ? multiplier : 1);
    }

    public void mark(String instrumentId, double price) {
        if (price > 0) lastPrices.put(instrumentId, price);
    }

    public double cashFlow() {
        return cashFlow;
    }

    public double realized() {
        return realized;
    }

    public double fees() {
        return fees;
    }

    public double unrealized() {
        double total = 0;
        for (Map.Entry<String, State> entry : positions.entrySet()) {
            State state = entry.getValue();
            if (state.netQty == 0) continue;
            Double mark = lastPrices.get(entry.getKey());
            if (mark == null || mark <= 0) continue;
            total += (mark - state.avgPrice) * state.netQty
                * multipliers.getOrDefault(entry.getKey(), 1.0);
        }
        return total;
    }

    /** True when every open position has a positive mark price. */
    public boolean allMarked() {
        for (Map.Entry<String, State> entry : positions.entrySet()) {
            if (entry.getValue().netQty == 0) continue;
            Double mark = lastPrices.get(entry.getKey());
            if (mark == null || mark <= 0) return false;
        }
        return true;
    }

    public double pnl() {
        return realized + unrealized() - fees;
    }

    public Position position(String instrumentId) {
        State state = positions.get(instrumentId);
        return state == null ? new Position(instrumentId, 0, 0) : new Position(instrumentId, state.netQty, state.avgPrice);
    }

    public double cash() {
        return cash;
    }

    public double netDelta(Map<String, Double> deltas) {
        double total = 0;
        for (Map.Entry<String, State> entry : positions.entrySet()) {
            double delta = deltas.getOrDefault(entry.getKey(), 0.0);
            total += entry.getValue().netQty * delta;
        }
        return total;
    }

    public double netVega(Map<String, Double> vegas) {
        double total = 0;
        for (Map.Entry<String, State> entry : positions.entrySet()) {
            total += entry.getValue().netQty * vegas.getOrDefault(entry.getKey(), 0.0);
        }
        return total;
    }

    /** Allocation-free iteration for callers on the strategy loop. */
    public void forEachOpen(java.util.function.BiConsumer<String, Integer> visitor) {
        for (Map.Entry<String, State> entry : positions.entrySet()) {
            if (entry.getValue().netQty == 0) continue;
            visitor.accept(entry.getKey(), entry.getValue().netQty);
        }
    }

    public Map<String, Position> snapshot() {
        Map<String, Position> out = new HashMap<>();
        positions.forEach((k, v) -> out.put(k, new Position(k, v.netQty, v.avgPrice)));
        return out;
    }

    /**
     * Replaces the locally cached position with an authoritative snapshot from
     * the execution layer. Used by the standalone strategy runner so strategy
     * risk checks see the same net position as the control plane / CTP.
     */
    public void replacePosition(String instrumentId, int netQty, double avgPrice) {
        State state = positions.computeIfAbsent(instrumentId, ignored -> new State());
        state.netQty = netQty;
        state.avgPrice = avgPrice;
    }

    public void clearPositions() {
        positions.clear();
    }
}
