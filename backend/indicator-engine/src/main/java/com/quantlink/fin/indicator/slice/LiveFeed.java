package com.quantlink.fin.indicator.slice;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Test/prototype live feed. The engine starts buffering before it captures
 * applyCut; events emitted during replay remain in this buffer and are
 * drained after replay reaches the cut.
 */
public final class LiveFeed {
    private final List<MarketEvent> buffered = new ArrayList<>();
    private Consumer<MarketEvent> liveConsumer;
    private boolean buffering;

    public synchronized void beginBuffer() {
        if (!buffering) buffered.clear();
        buffering = true;
    }

    public synchronized void endBuffer() {
        buffering = false;
    }

    public synchronized void subscribe(Consumer<MarketEvent> consumer) {
        liveConsumer = consumer;
    }

    public synchronized void publish(MarketEvent event) {
        if (buffering || liveConsumer == null) {
            buffered.add(event);
        } else {
            liveConsumer.accept(event);
        }
    }

    public synchronized List<MarketEvent> drainAfter(long nextPositionExclusive) {
        List<MarketEvent> out = new ArrayList<>();
        for (MarketEvent event : buffered) {
            if (event.nextPosition() > nextPositionExclusive) out.add(event);
        }
        buffered.clear();
        return out;
    }
}
