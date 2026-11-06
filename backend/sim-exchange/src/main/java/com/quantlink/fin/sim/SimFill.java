package com.quantlink.fin.sim;

public record SimFill(
    long clientOrderId,
    String instrumentId,
    SimSide side,
    double price,
    int qty,
    long timestampNanos
) {
}
