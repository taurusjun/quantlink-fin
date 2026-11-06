package com.quantlink.fin.replay;

import java.util.Arrays;

public record ReplayTick(
    String instrumentId,
    String tradingDay,
    long timestampNanos,
    double lastPrice,
    long volume,
    double openInterest,
    double[] bidPrices,
    int[] bidQtys,
    double[] askPrices,
    int[] askQtys,
    double tickSize,
    double upperLimit,
    double lowerLimit,
    boolean option
) {
    public ReplayTick {
        bidPrices = Arrays.copyOf(bidPrices, bidPrices.length);
        bidQtys = Arrays.copyOf(bidQtys, bidQtys.length);
        askPrices = Arrays.copyOf(askPrices, askPrices.length);
        askQtys = Arrays.copyOf(askQtys, askQtys.length);
    }

    public double bid1() {
        return bidPrices.length > 0 ? bidPrices[0] : 0.0;
    }

    public double ask1() {
        return askPrices.length > 0 ? askPrices[0] : 0.0;
    }
}
