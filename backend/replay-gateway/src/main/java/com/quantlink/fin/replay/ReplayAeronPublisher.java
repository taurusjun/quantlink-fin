package com.quantlink.fin.replay;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import io.aeron.Aeron;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class ReplayAeronPublisher implements AutoCloseable {
    private final MarketDataPublisher publisher;
    private final String venueId;
    private final String exchange;
    private final String engineId;
    private final long sourceSessionId;
    private final long sourcePublicationEpoch;
    private final long replayEpoch;
    private final String replaySessionId;
    private final long recordingId;
    private final String environment;
    private final ConcurrentHashMap<String, AtomicLong> seqByInstrument = new ConcurrentHashMap<>();
    private final AtomicLong framePosition = new AtomicLong();

    public ReplayAeronPublisher(Aeron aeron) {
        this(aeron, com.quantlink.fin.aeron.AeronStreams.CHANNEL,
            com.quantlink.fin.aeron.AeronStreams.MARKET_DATA,
            "REPLAY", "SHFE", "replay-engine", 1, 1, 1,
            "replay-session", 1, "REPLAY");
    }

    public ReplayAeronPublisher(Aeron aeron, String channel, int stream) {
        this(aeron, channel, stream, "REPLAY", "SHFE", "replay-engine", 1, 1, 1,
            "replay-session", 1, "REPLAY");
    }

    public ReplayAeronPublisher(Aeron aeron, String channel, int stream,
                                String venueId, String exchange, String engineId,
                                long sourceSessionId, long sourcePublicationEpoch,
                                long replayEpoch, String replaySessionId,
                                long recordingId, String environment) {
        this.publisher = new MarketDataPublisher(aeron, channel, stream);
        this.venueId = venueId;
        this.exchange = exchange;
        this.engineId = engineId;
        this.sourceSessionId = sourceSessionId;
        this.sourcePublicationEpoch = sourcePublicationEpoch;
        this.replayEpoch = replayEpoch;
        this.replaySessionId = replaySessionId;
        this.recordingId = recordingId;
        this.environment = environment;
    }

    /** Waits for a subscriber so a short replay is not dropped on the floor. */
    public boolean awaitSubscriber(long timeoutMs) {
        return publisher.awaitConnected(timeoutMs);
    }

    public void publish(ReplayTick tick) {
        publish(tick, tick.timestampNanos());
    }

    public void publish(ReplayTick tick, long timestampNanos) {
        long seq = seqByInstrument
            .computeIfAbsent(tick.instrumentId(), ignored -> new AtomicLong())
            .incrementAndGet();
        publisher.publishReplay(toMessage(tick, timestampNanos), venueId, exchange,
            sourceSessionId, sourcePublicationEpoch, seq, System.currentTimeMillis() * 1_000_000L,
            environment, replayEpoch, replaySessionId, recordingId,
            framePosition.incrementAndGet(), engineId);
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
