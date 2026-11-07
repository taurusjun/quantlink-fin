package com.quantlink.fin.sim;

public record SimFill(
    long clientOrderId,
    String instrumentId,
    SimSide side,
    double price,
    int qty,
    long timestampNanos,
    String requestId,
    String strategyKey
) {
    public SimFill(long clientOrderId, String instrumentId, SimSide side,
                   double price, int qty, long timestampNanos) {
        this(clientOrderId, instrumentId, side, price, qty, timestampNanos, "", "");
    }
}
