package com.quantlink.fin.sim;

public record SimOrderUpdate(
    long clientOrderId,
    String instrumentId,
    SimSide side,
    SimOrderStatus status,
    int filledQty,
    int remainingQty,
    double avgPrice,
    String reason
) {
}
