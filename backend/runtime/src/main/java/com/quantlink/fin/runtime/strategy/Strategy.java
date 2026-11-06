package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.aeron.MarketDataMessage;

public interface Strategy {
    String id();

    default void onStart(StrategyContext context) {
    }

    void onMarketData(StrategyContext context, MarketDataMessage message);

    default void onTimer(StrategyContext context, long nowNanos) {
    }

    default void onStop(StrategyContext context) {
    }
}
