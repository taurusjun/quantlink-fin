package com.quantlink.fin.control.telemetry;

import com.quantlink.fin.telemetry.AsyncTelemetrySink;
import com.quantlink.fin.telemetry.ClickHouseTelemetrySink;
import com.quantlink.fin.telemetry.NoopTelemetrySink;
import com.quantlink.fin.telemetry.TelemetrySink;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class TelemetryConfig {
    @Bean(destroyMethod = "close")
    public TelemetrySink telemetrySink(
        @Value("${qf.telemetry.enabled:true}") boolean enabled,
        @Value("${qf.clickhouse.host:127.0.0.1}") String host,
        @Value("${qf.clickhouse.port:8123}") int port,
        @Value("${qf.clickhouse.db:quantlink_fin}") String database,
        @Value("${qf.clickhouse.user:default}") String user,
        @Value("${qf.clickhouse.password:}") String password,
        @Value("${qf.clickhouse.timeout-ms:3000}") long timeoutMs,
        @Value("${qf.telemetry.queue-capacity:20000}") int capacity
    ) {
        if (!enabled) {
            return NoopTelemetrySink.INSTANCE;
        }
        ClickHouseTelemetrySink.Config config = new ClickHouseTelemetrySink.Config(
            host, port, database, user, password, Duration.ofMillis(timeoutMs));
        return new AsyncTelemetrySink(new ClickHouseTelemetrySink(config), capacity, 500);
    }
}
