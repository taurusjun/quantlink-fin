package com.quantlink.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import net.logstash.logback.composite.AbstractJsonProvider;
import org.slf4j.MDC;
import tools.jackson.core.JsonGenerator;

/** Writes the common envelope fields once, with stable JSON types. */
public final class CommonFieldsJsonProvider extends AbstractJsonProvider<ILoggingEvent> {
    @Override
    public void writeTo(JsonGenerator generator, ILoggingEvent event) {
        generator.writeStringProperty("schema_version", "1");
        generator.writeStringProperty("service", value("service"));
        generator.writeStringProperty("instance", value("instance"));
        generator.writeStringProperty("host", value("host"));
        generator.writeNumberProperty("pid", ProcessHandle.current().pid());
        final String requestId = MDC.get("requestId");
        if (requestId != null && !requestId.isBlank()) {
            generator.writeStringProperty("request_id", requestId);
        }
    }

    private static String value(String key) {
        final String value = MDC.get(key);
        if (value != null && !value.isBlank()) {
            return value;
        }
        // threads created after LoggingContext.install have no MDC: fall back to
        // the process defaults so service/instance never degrade to "unknown"
        final String fallback = System.getProperty("quantlink." + key);
        return fallback == null || fallback.isBlank() ? "unknown" : fallback;
    }
}
