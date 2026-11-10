package com.quantlink.fin.runner;

public final class OrderGatewayFactory {
    private OrderGatewayFactory() {
    }

    public static OrderGateway create(RunnerConfig config, ControlPlaneClient client) {
        String mode = config.get("orderMode", "");
        boolean aeron = "aeron".equalsIgnoreCase(mode)
            || (mode.isBlank() && !config.aeronDir().isBlank()
                && config.getInt("orderStream", 0) > 0);
        if (!aeron) {
            // P0-08: there is no HTTP execution fallback. A runner without an
            // Aeron order stream cannot see real positions, so starting it would
            // risk a naked position at the venue.
            throw new IllegalStateException("order gateway requires aeron mode: "
                + "orderMode=" + mode + " aeronDir=" + config.aeronDir()
                + " orderStream=" + config.getInt("orderStream", 0));
        }
        try {
            return new AeronOrderGateway(config, client);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Aeron order gateway unavailable: "
                + ex.getMessage(), ex);
        }
    }
}
