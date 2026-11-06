package com.quantlink.fin.runtime.engine;

import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.runtime.order.RuntimeOrderClient;
import com.quantlink.fin.runtime.order.RuntimeOrderCodec;
import io.aeron.Aeron;

import java.util.function.Consumer;

public final class RuntimeAeronService implements AutoCloseable {
    private final RuntimeEngine engine;
    private final MarketDataSubscriber marketData;
    private final RuntimeOrderClient orders;

    public RuntimeAeronService(Aeron aeron, RuntimeEngine engine, RuntimeOrderClient orders) {
        this.engine = engine;
        this.marketData = new MarketDataSubscriber(aeron);
        this.orders = orders;
    }

    public boolean isConnected() {
        return marketData.isConnected() && orders.isConnected();
    }

    public int poll(int fragmentLimit, Consumer<RuntimeOrderCodec.OrderUpdateEvent> updateConsumer) {
        int md = marketData.poll(engine::onMarketData, fragmentLimit);
        int updates = orders.poll(updateConsumer, fragmentLimit);
        return md + updates;
    }

    public RuntimeOrderClient orders() {
        return orders;
    }

    @Override
    public void close() {
        marketData.close();
    }
}
