package com.quantlink.fin.telemetry;

public final class NoopTelemetrySink implements TelemetrySink {
    public static final NoopTelemetrySink INSTANCE = new NoopTelemetrySink();

    private NoopTelemetrySink() {
    }

    @Override
    public void write(TelemetryEvent event) {
    }
}
