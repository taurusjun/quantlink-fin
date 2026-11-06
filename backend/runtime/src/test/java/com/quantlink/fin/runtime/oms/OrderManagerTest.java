package com.quantlink.fin.runtime.oms;

import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderManagerTest {
    @Test
    void createsUpdatesAndCancels() {
        OrderManager manager = new OrderManager();
        OrderManager.ManagedOrder order = manager.create(new OrderIntent(
            "test", "au2612", Side.BUY, 918.42, 3, false, TimeInForce.DAY));
        assertEquals(OrderManager.Status.NEW, order.status());
        assertEquals(1, manager.openCount());

        manager.onUpdate(order.orderId(), OrderManager.Status.PARTIAL, 1, 2);
        assertEquals(2, manager.get(order.orderId()).remainingQty());

        manager.onUpdate(order.orderId(), OrderManager.Status.FILLED, 3, 0);
        assertEquals(0, manager.openCount());

        OrderManager.ManagedOrder second = manager.create(new OrderIntent(
            "test", "au2612", Side.SELL, 919.0, 1, false, TimeInForce.DAY));
        manager.cancel(second.orderId());
        assertEquals(OrderManager.Status.CANCELED, manager.get(second.orderId()).status());
    }
}
