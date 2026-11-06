package com.quantlink.fin.runtime.strategy;

import com.quantlink.fin.runtime.order.OrderIntent;

@FunctionalInterface
public interface OrderSink {
    void send(OrderIntent intent);
}
