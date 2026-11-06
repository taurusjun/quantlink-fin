package com.quantlink.fin.runtime.order;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.runtime.strategy.OrderSink;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.BusySpinIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;

import java.util.function.Consumer;

public final class RuntimeOrderClient implements OrderSink, AutoCloseable {
    private final Publication orders;
    private final Subscription updates;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[1024]);
    private final BusySpinIdleStrategy idle = new BusySpinIdleStrategy();

    public RuntimeOrderClient(Aeron aeron) {
        this.orders = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
        this.updates = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
    }

    @Override
    public void send(OrderIntent intent) {
        int length = RuntimeOrderCodec.encode(intent, buffer, 0);
        long result;
        do {
            result = orders.offer(buffer, 0, length);
            if (result < 0) {
                idle.idle();
            }
        } while (result < 0);
    }

    public int poll(Consumer<RuntimeOrderCodec.OrderUpdateEvent> consumer, int fragmentLimit) {
        return updates.poll((buffer, offset, length, header) ->
            consumer.accept(RuntimeOrderCodec.decodeUpdate(buffer, offset, length)), fragmentLimit);
    }

    public boolean isConnected() {
        return orders.isConnected();
    }

    @Override
    public void close() {
        orders.close();
        updates.close();
    }
}
