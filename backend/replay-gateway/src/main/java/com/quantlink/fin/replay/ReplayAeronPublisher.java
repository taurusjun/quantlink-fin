package com.quantlink.fin.replay;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import io.aeron.Aeron;

import java.nio.file.Path;
import java.util.Set;
import java.util.function.Consumer;

public final class ReplayAeronPublisher implements AutoCloseable {
    private final MarketDataPublisher publisher;

    public ReplayAeronPublisher(Aeron aeron) {
        this(aeron, com.quantlink.fin.aeron.AeronStreams.CHANNEL,
            com.quantlink.fin.aeron.AeronStreams.MARKET_DATA);
    }

    public ReplayAeronPublisher(Aeron aeron, String channel, int stream) {
        this.publisher = new MarketDataPublisher(aeron, channel, stream);
    }

    public void publish(ReplayTick tick) {
        publish(tick, tick.timestampNanos());
    }

    public void publish(ReplayTick tick, long timestampNanos) {
        publisher.publish(toMessage(tick, timestampNanos));
    }

    public ReplayStats replay(Path file, Set<String> symbols, long limit) throws Exception {
        return replay(file, symbols, limit, ignored -> {
        });
    }

    public ReplayStats replay(Path file, Set<String> symbols, long limit, Consumer<ReplayTick> observer)
        throws Exception {
        U50CsvReplayReader reader = new U50CsvReplayReader(file, symbols, limit);
        return reader.replay(tick -> {
            publish(tick);
            observer.accept(tick);
        });
    }

    static MarketDataMessage toMessage(ReplayTick tick) {
        return toMessage(tick, tick.timestampNanos());
    }

    static MarketDataMessage toMessage(ReplayTick tick, long timestampNanos) {
        return new MarketDataMessage(
            tick.instrumentId(),
            timestampNanos,
            tick.lastPrice(),
            tick.volume(),
            tick.openInterest(),
            pad(tick.bidPrices()),
            pad(tick.bidQtys()),
            pad(tick.askPrices()),
            pad(tick.askQtys()),
            false
        );
    }

    private static double[] pad(double[] values) {
        double[] out = new double[5];
        System.arraycopy(values, 0, out, 0, Math.min(values.length, 5));
        return out;
    }

    private static int[] pad(int[] values) {
        int[] out = new int[5];
        System.arraycopy(values, 0, out, 0, Math.min(values.length, 5));
        return out;
    }

    @Override
    public void close() {
        publisher.close();
    }
}
