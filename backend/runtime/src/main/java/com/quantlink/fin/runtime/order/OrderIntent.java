package com.quantlink.fin.runtime.order;

public record OrderIntent(
    String strategyId,
    String instrumentId,
    Side side,
    double price,
    int qty,
    boolean market,
    TimeInForce timeInForce
) {
    public OrderIntent {
        if (strategyId == null || strategyId.isBlank()) {
            throw new IllegalArgumentException("strategyId is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (qty <= 0) {
            throw new IllegalArgumentException("qty must be positive");
        }
        if (!market && price <= 0) {
            throw new IllegalArgumentException("limit price must be positive");
        }
        if (timeInForce == null) {
            timeInForce = TimeInForce.DAY;
        }
    }
}
