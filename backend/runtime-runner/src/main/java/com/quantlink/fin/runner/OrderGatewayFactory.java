package com.quantlink.fin.runner;

public final class OrderGatewayFactory {
    private OrderGatewayFactory() {
    }

    public static OrderGateway create(RunnerConfig config, ControlPlaneClient client) {
        String mode = config.get("orderMode", "");
        boolean aeron = "aeron".equalsIgnoreCase(mode)
            || (mode.isBlank() && !config.aeronDir().isBlank()
                && config.getInt("orderStream", 0) > 0);
        if (aeron) {
            try {
                return new AeronOrderGateway(config, client);
            } catch (RuntimeException ex) {
                throw new IllegalStateException("Aeron order gateway unavailable: "
                    + ex.getMessage(), ex);
            }
        }
        return new HttpOrderGateway(client, config.strategyId());
    }
}
