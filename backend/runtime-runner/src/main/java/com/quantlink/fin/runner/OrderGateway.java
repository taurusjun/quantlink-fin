package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.order.OrderIntent;

import java.util.List;
import java.util.Map;

/** Execution transport used by a strategy runner. */
public interface OrderGateway extends AutoCloseable {
    Long submit(OrderIntent intent) throws Exception;

    boolean cancel(long clientOrderId);

    List<Map<String, Object>> openOrders();

    List<ControlPlaneClient.Position> positions();

    boolean ready();

    @Override
    void close();
}
