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

    default double alignPrice(String instrumentId,
                              com.quantlink.fin.runtime.order.Side side,
                              double price) {
        return price;
    }

    /** Counterparty this gateway routes to, used to attribute PnL/positions. */
    default String counterpartyId() {
        return "";
    }

    /** Exchange for an instrument, used to attribute PnL/positions. */
    default String exchangeFor(String instrumentId) {
        return "";
    }

    /** P0-06b: true when the instrument is inside its pre-close window. */
    default boolean nearSessionEnd(String instrumentId, int minutesBefore, long nowMillis) {
        return false;
    }

    default long backpressureCount() {
        return 0;
    }

    default long controlPlaneLagMs() {
        return 0;
    }

    default int queueDepth() {
        return openOrders().size();
    }

    @Override
    void close();
}
