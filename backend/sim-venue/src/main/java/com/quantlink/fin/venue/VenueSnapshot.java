package com.quantlink.fin.venue;

import java.util.List;

/** Durable state of one simulated venue account. */
public record VenueSnapshot(
    int version,
    long sequence,
    String accountId,
    double cash,
    double fees,
    List<Position> positions,
    List<Order> orders
) {
    public static final int CURRENT_VERSION = 2;

    public VenueSnapshot {
        positions = positions == null ? List.of() : List.copyOf(positions);
        orders = orders == null ? List.of() : List.copyOf(orders);
    }

    public record Position(String instrumentId, int netQty, double avgPrice,
                           double realisedPnl, int todayLong, int todayShort,
                           int yesterdayLong, int yesterdayShort) {
    }

    public record Order(long clientOrderId, String instrumentId, String side,
                        double price, int qty, int remaining, int filled,
                        double filledAmount, boolean market, String timeInForce,
                        String requestId, String strategyKey, String accountId,
                        String offset) {
    }
}
