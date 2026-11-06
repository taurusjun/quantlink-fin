package com.quantlink.fin.telemetry;

import java.util.ArrayList;
import java.util.List;

public final class InMemoryTelemetrySink implements TelemetrySink {
    private final List<TelemetryEvent> events = new ArrayList<>();

    @Override
    public void write(TelemetryEvent event) {
        events.add(event);
    }

    public List<TelemetryEvent> events() {
        return List.copyOf(events);
    }
}
