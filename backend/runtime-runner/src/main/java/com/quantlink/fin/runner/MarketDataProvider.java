package com.quantlink.fin.runner;

import java.util.List;

interface MarketDataProvider extends AutoCloseable {
    List<ControlPlaneClient.Tick> ticks() throws Exception;

    @Override
    default void close() {
    }
}
