package com.quantlink.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class OrderLogTest {
    @Test
    void writesTheSharedOrderFields() throws Exception {
        Path directory = Files.createTempDirectory("quantlink-order-log-test");
        System.setProperty("LOG_DIR", directory.toString());

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.reset();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(getClass().getResource("/logback-test.xml"));

        try {
            LoggingContext.install("simvenue", "sim-test");
            Logger log = context.getLogger("order-test");
            log.info("order accepted", OrderLog.event("simvenue.order.accepted", Map.of(
                "order_id", "1001",
                "order_ref", "000000000001",
                "exchange_id", "SHFE",
                "venue_id", "SIMVENUE",
                "instrument", "au2612",
                "account_id", "SIMVENUE01",
                "side", "BUY",
                "offset", "OPEN",
                "status", "accepted")));
        } finally {
            context.stop();
            System.clearProperty("LOG_DIR");
        }

        List<String> lines = Files.readAllLines(directory.resolve("test.log"));
        assertTrue(!lines.isEmpty(), "no log line written");
        JsonNode node = new ObjectMapper().readTree(lines.get(0));
        assertEquals("order", node.path("type").asText());
        assertEquals("simvenue.order.accepted", node.path("event").asText());
        assertEquals("1001", node.path("order_id").asText());
        assertEquals("SHFE", node.path("exchange_id").asText());
        assertEquals("SIMVENUE", node.path("venue_id").asText());
        assertEquals("au2612", node.path("instrument").asText());
        assertEquals("SIMVENUE01", node.path("account_id").asText());
        assertEquals("BUY", node.path("side").asText());
        assertEquals("accepted", node.path("status").asText());
        assertEquals("order accepted", node.path("message").asText());
    }
}
