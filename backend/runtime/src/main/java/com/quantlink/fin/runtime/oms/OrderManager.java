package com.quantlink.fin.runtime.oms;

import com.quantlink.fin.runtime.order.OrderIntent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

public final class OrderManager {
    public enum Status {
        NEW,
        OPEN,
        PARTIAL,
        FILLED,
        CANCELED,
        REJECTED
    }

    public record ManagedOrder(
        long orderId,
        OrderIntent intent,
        Status status,
        int filledQty,
        int remainingQty
    ) {
    }

    private final AtomicLong sequence = new AtomicLong(1000);
    private final Map<Long, ManagedOrder> orders = new LinkedHashMap<>();

    public ManagedOrder create(OrderIntent intent) {
        long id = sequence.incrementAndGet();
        ManagedOrder order = new ManagedOrder(id, intent, Status.NEW, 0, intent.qty());
        orders.put(id, order);
        return order;
    }

    public ManagedOrder onUpdate(long orderId, Status status, int filledQty, int remainingQty) {
        ManagedOrder current = orders.get(orderId);
        if (current == null) {
            throw new IllegalArgumentException("unknown order: " + orderId);
        }
        ManagedOrder updated = new ManagedOrder(orderId, current.intent(), status, filledQty, remainingQty);
        orders.put(orderId, updated);
        return updated;
    }

    public ManagedOrder cancel(long orderId) {
        ManagedOrder current = orders.get(orderId);
        if (current == null) {
            throw new IllegalArgumentException("unknown order: " + orderId);
        }
        ManagedOrder canceled = new ManagedOrder(orderId, current.intent(), Status.CANCELED,
            current.filledQty(), current.remainingQty());
        orders.put(orderId, canceled);
        return canceled;
    }

    public ManagedOrder get(long orderId) {
        return orders.get(orderId);
    }

    public Collection<ManagedOrder> all() {
        return orders.values();
    }

    public long openCount() {
        return orders.values().stream().filter(o ->
            o.status() == Status.NEW || o.status() == Status.OPEN || o.status() == Status.PARTIAL).count();
    }
}
