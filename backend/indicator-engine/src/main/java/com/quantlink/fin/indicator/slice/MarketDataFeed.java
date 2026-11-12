package com.quantlink.fin.indicator.slice;

import java.util.function.Consumer;

/** Live market-data feed seam; production binds this to Aeron. */
public interface MarketDataFeed extends AutoCloseable {
    void subscribe(Consumer<MarketEvent> sink);

    @Override
    void close();
}
