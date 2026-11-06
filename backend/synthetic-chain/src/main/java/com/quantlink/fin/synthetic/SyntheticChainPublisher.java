package com.quantlink.fin.synthetic;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import io.aeron.Aeron;

import java.util.List;

public final class SyntheticChainPublisher implements AutoCloseable {
    private final MarketDataPublisher publisher;

    public SyntheticChainPublisher(Aeron aeron) {
        this.publisher = new MarketDataPublisher(aeron);
    }

    public void publish(List<SyntheticOption> chain, long timestampNanos) {
        for (SyntheticOption option : chain) {
            publisher.publish(new MarketDataMessage(
                option.instrumentId(),
                timestampNanos,
                option.theo(),
                0,
                0,
                new double[]{option.bid(), 0, 0, 0, 0},
                new int[]{10, 0, 0, 0, 0},
                new double[]{option.ask(), 0, 0, 0, 0},
                new int[]{10, 0, 0, 0, 0},
                true
            ));
        }
    }

    @Override
    public void close() {
        publisher.close();
    }
}
