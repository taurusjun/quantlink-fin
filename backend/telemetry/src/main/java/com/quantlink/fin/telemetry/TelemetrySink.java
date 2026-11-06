package com.quantlink.fin.telemetry;

import java.util.List;

public interface TelemetrySink extends AutoCloseable {
    void write(TelemetryEvent event);

    default void writeAll(List<? extends TelemetryEvent> events) {
        events.forEach(this::write);
    }

    @Override
    default void close() {
    }
}
