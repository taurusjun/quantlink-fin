package com.quantlink.logging;

import java.util.LinkedHashMap;
import java.util.Map;
import net.logstash.logback.argument.StructuredArgument;
import net.logstash.logback.argument.StructuredArguments;

/** Emits structured order fields with the shared C++/Java field names. */
public final class OrderLog {
    private OrderLog() {
    }

    public static StructuredArgument event(String event, Map<String, ?> fields) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("event", event);
        envelope.put("type", "order");
        envelope.putAll(QuantLinkLog.sanitize(fields));
        return StructuredArguments.entries(envelope);
    }
}
