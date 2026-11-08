package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import io.aeron.Aeron;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Direct Aeron market-data subscription for the strategy hot path. */
final class AeronMarketData implements MarketDataProvider {
    private final Aeron aeron;
    private final MarketDataSubscriber subscriber;
    private final Map<String, ControlPlaneClient.Tick> latest = new ConcurrentHashMap<>();
    private final Thread worker;
    private volatile boolean running = true;

    AeronMarketData(RunnerConfig config) {
        Aeron.Context context = new Aeron.Context();
        if (!config.aeronDir().isBlank()) {
            context.aeronDirectoryName(config.aeronDir());
        }
        this.aeron = Aeron.connect(context);
        this.subscriber = new MarketDataSubscriber(aeron, config.mdChannel(), config.mdStream());
        this.worker = new Thread(this::run, "qf-runner-md");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            subscriber.poll(this::accept, 10);
            try {
                Thread.sleep(1);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void accept(MarketDataMessage message) {
        double[] bidPrices = message.bidPrices();
        double[] askPrices = message.askPrices();
        if (bidPrices.length == 0 || askPrices.length == 0) return;
        int[] bidQtys = message.bidQtys();
        int[] askQtys = message.askQtys();
        latest.put(message.instrumentId(), new ControlPlaneClient.Tick(
            message.instrumentId(),
            message.lastPrice(),
            bidPrices[0],
            askPrices[0],
            bidQtys.length == 0 ? 0 : bidQtys[0],
            askQtys.length == 0 ? 0 : askQtys[0],
            message.timestampNanos() / 1_000_000L,
            "aeron",
            bidPrices, bidQtys, askPrices, askQtys
        ));
    }

    @Override
    public List<ControlPlaneClient.Tick> ticks() {
        return new ArrayList<>(latest.values());
    }

    @Override
    public void close() {
        running = false;
        subscriber.close();
        aeron.close();
    }
}
