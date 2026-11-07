package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.order.OrderIntent;

import java.util.List;
import java.util.Map;

/** Compatibility transport for environments that have not enabled Aeron orders. */
public final class HttpOrderGateway implements OrderGateway {
    private final ControlPlaneClient client;
    private final String strategyId;

    public HttpOrderGateway(ControlPlaneClient client, String strategyId) {
        this.client = client;
        this.strategyId = strategyId;
    }

    @Override
    public Long submit(OrderIntent intent) throws Exception {
        Map<String, Object> result = client.submit(intent);
        Object id = result.get("clientOrderId");
        return id instanceof Number number ? number.longValue()
            : id == null ? null : Long.parseLong(String.valueOf(id));
    }

    @Override
    public boolean cancel(long clientOrderId) {
        try {
            client.cancelOrder(clientOrderId);
            return true;
        } catch (Exception ex) {
            System.err.println("[order] HTTP cancel failed " + clientOrderId + ": " + ex.getMessage());
            return false;
        }
    }

    @Override
    public List<Map<String, Object>> openOrders() {
        try {
            return client.openOrders(strategyId);
        } catch (Exception ex) {
            System.err.println("[order] HTTP open orders failed: " + ex.getMessage());
            return List.of();
        }
    }

    @Override
    public List<ControlPlaneClient.Position> positions() {
        try {
            return client.positions();
        } catch (Exception ex) {
            System.err.println("[order] HTTP positions failed: " + ex.getMessage());
            return List.of();
        }
    }

    @Override
    public boolean ready() {
        return true;
    }

    @Override
    public void close() {
    }
}
