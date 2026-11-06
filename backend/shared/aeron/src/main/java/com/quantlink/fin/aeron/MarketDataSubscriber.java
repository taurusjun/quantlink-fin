package com.quantlink.fin.aeron;

import io.aeron.Aeron;
import io.aeron.Subscription;

import java.util.function.Consumer;

public final class MarketDataSubscriber implements AutoCloseable {
    private final Subscription subscription;

    public MarketDataSubscriber(Aeron aeron) {
        this.subscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.MARKET_DATA);
    }

    public int poll(Consumer<MarketDataMessage> consumer, int fragmentLimit) {
        return subscription.poll((buffer, offset, length, header) -> {
            consumer.accept(MarketDataCodec.decode(buffer, offset, length));
        }, fragmentLimit);
    }

    public boolean isConnected() {
        return subscription.isConnected();
    }

    @Override
    public void close() {
        subscription.close();
    }
}
