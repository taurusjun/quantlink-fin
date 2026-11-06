package com.quantlink.fin.runtime.indicator;

import com.quantlink.fin.aeron.MarketDataMessage;

public interface Indicator {
    String id();

    void onMarketData(MarketDataMessage message);

    double value(String instrumentId);
}
