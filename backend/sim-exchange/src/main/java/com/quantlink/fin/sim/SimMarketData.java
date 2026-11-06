package com.quantlink.fin.sim;

public record SimMarketData(
    String instrumentId,
    double[] bidPrices,
    int[] bidQtys,
    double[] askPrices,
    int[] askQtys
) {
    public SimMarketData {
        if (bidPrices.length != bidQtys.length || askPrices.length != askQtys.length) {
            throw new IllegalArgumentException("price/qty length mismatch");
        }
        bidPrices = bidPrices.clone();
        bidQtys = bidQtys.clone();
        askPrices = askPrices.clone();
        askQtys = askQtys.clone();
    }
}
