package com.quantlink.fin.indicator.slice;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * In-memory Archive used by the vertical slice. Positions are logical byte
 * positions: nextPosition = position + fragmentLength, never position + 1.
 */
public final class InMemoryArchive implements Archive {
    private final long recordingId;
    private final int streamId;
    private final List<MarketEvent> events = new ArrayList<>();

    public InMemoryArchive(long recordingId, int streamId) {
        this.recordingId = recordingId;
        this.streamId = streamId;
    }

    public void append(MarketEvent event) {
        Objects.requireNonNull(event, "event");
        if (events.isEmpty()) {
            events.add(event);
            return;
        }
        MarketEvent last = events.get(events.size() - 1);
        if (event.position() < last.nextPosition()) {
            throw new IllegalArgumentException("events must be appended in position order");
        }
        events.add(event);
    }

    public List<MarketEvent> events() {
        return List.copyOf(events);
    }

    @Override
    public long firstPosition(long recordingId) {
        if (recordingId != this.recordingId || events.isEmpty()) return 0;
        return events.get(0).position();
    }

    @Override
    public void replay(long recordingId, long fromPosition, long toPositionExclusive,
                       java.util.function.Consumer<MarketEvent> consumer) {
        if (recordingId != this.recordingId) {
            throw new IllegalArgumentException("unknown recording: " + recordingId);
        }
        for (MarketEvent event : events) {
            if (event.position() >= fromPosition
                && event.nextPosition() <= toPositionExclusive) {
                consumer.accept(event);
            }
        }
    }

    @Override
    public StreamCut lastCut() {
        if (events.isEmpty()) {
            return new StreamCut(recordingId, streamId, 0, 0, 0, 0);
        }
        MarketEvent last = events.get(events.size() - 1);
        return new StreamCut(recordingId, streamId, last.sessionId(),
            last.position(), last.nextPosition(), last.eventTimeMillis());
    }
}
