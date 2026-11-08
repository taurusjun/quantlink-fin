package com.quantlink.fin.sim;

public record SimOrderRequest(
    long clientOrderId,
    String instrumentId,
    SimSide side,
    double price,
    int qty,
    boolean market,
    SimTimeInForce timeInForce,
    String requestId,
    String strategyKey,
    String accountId,
    String offset,
    String targetAgentId,
    long fencingToken
) {
    public SimOrderRequest(long clientOrderId, String instrumentId, SimSide side,
                           double price, int qty, boolean market,
                           SimTimeInForce timeInForce) {
        this(clientOrderId, instrumentId, side, price, qty, market, timeInForce,
            "", "", "", "OPEN", "", 0);
    }

    public SimOrderRequest(long clientOrderId, String instrumentId, SimSide side,
                           double price, int qty, boolean market,
                           SimTimeInForce timeInForce, String requestId, String strategyKey,
                           String accountId, String offset) {
        this(clientOrderId, instrumentId, side, price, qty, market, timeInForce,
            requestId, strategyKey, accountId, offset, "", 0);
    }

    public SimOrderRequest(long clientOrderId, String instrumentId, SimSide side,
                           double price, int qty, boolean market,
                           SimTimeInForce timeInForce, String requestId, String strategyKey) {
        this(clientOrderId, instrumentId, side, price, qty, market, timeInForce,
            requestId, strategyKey, "", "OPEN", "", 0);
    }

    public SimOrderRequest {
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (qty <= 0) {
            throw new IllegalArgumentException("qty must be positive");
        }
        if (!market && price <= 0) {
            throw new IllegalArgumentException("limit price must be positive");
        }
        if (timeInForce == null) timeInForce = SimTimeInForce.DAY;
        if (requestId == null) requestId = "";
        if (strategyKey == null) strategyKey = "";
        if (accountId == null) accountId = "";
        if (offset == null || offset.isBlank()) offset = "OPEN";
        if (targetAgentId == null) targetAgentId = "";
    }
}
