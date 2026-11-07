package com.quantlink.fin.runner;

import java.util.List;

final class ControlPlaneMarketData implements MarketDataProvider {
    private final ControlPlaneClient client;

    ControlPlaneMarketData(ControlPlaneClient client) {
        this.client = client;
    }

    @Override
    public List<ControlPlaneClient.Tick> ticks() throws Exception {
        return client.ticks();
    }
}
