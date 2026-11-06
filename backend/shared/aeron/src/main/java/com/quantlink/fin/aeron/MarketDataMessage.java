package com.quantlink.fin.aeron;

public record MarketDataMessage(
    String instrumentId,
    long timestampNanos,
    double lastPrice,
    long volume,
    double openInterest,
    double[] bidPrices,
    int[] bidQtys,
    double[] askPrices,
    int[] askQtys,
    boolean synthetic
) {
    public MarketDataMessage {
        bidPrices = bidPrices.clone();
        bidQtys = bidQtys.clone();
        askPrices = askPrices.clone();
        askQtys = askQtys.clone();
    }
}
