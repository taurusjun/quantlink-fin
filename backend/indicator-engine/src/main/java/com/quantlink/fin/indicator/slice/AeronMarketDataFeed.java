package com.quantlink.fin.indicator.slice;

import io.aeron.Aeron;
import io.aeron.Subscription;
import org.agrona.concurrent.BusySpinIdleStrategy;

import java.util.function.Consumer;

/** Live Aeron market-data feed for indicator runtime. */
public final class AeronMarketDataFeed implements MarketDataFeed {
    private final Subscription subscription;
    private final SbeMarketEventDecoder decoder;
    private final Thread worker;
    private volatile boolean running = true;

    public AeronMarketDataFeed(Aeron aeron, String channel, int stream,
                               String defaultCounterparty, String defaultExchange) {
        this.subscription = aeron.addSubscription(channel, stream);
        this.decoder = new SbeMarketEventDecoder(defaultCounterparty, defaultExchange);
        this.worker = new Thread(this::run, "qf-indicator-live");
        this.worker.setDaemon(true);
    }

    @Override
    public void subscribe(Consumer<MarketEvent> sink) {
        this.sink = sink;
        worker.start();
    }

    private volatile Consumer<MarketEvent> sink;

    private void run() {
        BusySpinIdleStrategy idle = new BusySpinIdleStrategy();
        while (running && !Thread.currentThread().isInterrupted()) {
            int fragments = subscription.poll((buffer, offset, length, header) -> {
                long frameEnd = header.position();
                int frameLength = header.frameLength();
                MarketEvent event = decoder.decode(buffer, offset, length,
                    frameEnd - frameLength, frameLength, header.sessionId());
                if (event != null && sink != null) sink.accept(event);
            }, 10);
            if (fragments == 0) idle.idle();
        }
    }

    @Override
    public void close() {
        running = false;
        subscription.close();
    }
}
