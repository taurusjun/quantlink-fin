package com.quantlink.fin.sim;

public record SimOrderUpdate(
    long clientOrderId,
    String instrumentId,
    SimSide side,
    SimOrderStatus status,
    int filledQty,
    int remainingQty,
    double avgPrice,
    String reason,
    String requestId,
    String strategyKey
) {
    public SimOrderUpdate(long clientOrderId, String instrumentId, SimSide side,
                          SimOrderStatus status, int filledQty, int remainingQty,
                          double avgPrice, String reason) {
        this(clientOrderId, instrumentId, side, status, filledQty, remainingQty,
            avgPrice, reason, "", "");
    }
}
