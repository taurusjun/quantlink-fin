package com.quantlink.fin.runner;

final class MarketDataProviderFactory {
    private MarketDataProviderFactory() {
    }

    static MarketDataProvider create(RunnerConfig config, ControlPlaneClient client) {
        if (config.mdStream() > 0) {
            return new AeronMarketData(config, client);
        }
        return new ControlPlaneMarketData(client);
    }
}
