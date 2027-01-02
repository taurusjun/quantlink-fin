package com.quantlink.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.logstash.logback.argument.StructuredArguments;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;

class LogEnvelopeTest {
    @Test
    void writesTheCrossLanguageEnvelope() throws Exception {
        Path directory = Files.createTempDirectory("quantlink-logging-test");
        System.setProperty("LOG_DIR", directory.toString());
        System.setProperty("quantlink.deployEnv", "shadow");

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.reset();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(getClass().getResource("/logback-test.xml"));

        try {
            LoggingContext.install("test-service", "test-instance");
            Logger log = context.getLogger("test");
            log.info("hello {}", QuantLinkLog.event("test.event"),
                StructuredArguments.kv("order_id", "42"));
        } finally {
            context.stop();
            System.clearProperty("LOG_DIR");
            System.clearProperty("quantlink.deployEnv");
        }

        Path logFile = directory.resolve("test.log");
        List<String> lines = Files.readAllLines(logFile);
        assertFalse(lines.isEmpty(), "no log line written");
        JsonNode node = new ObjectMapper().readTree(lines.get(0));

        assertEquals("1", node.path("schema_version").asText());
        assertEquals("shadow", node.path("deploy_env").asText());
        assertEquals("test-service", node.path("service").asText());
        assertEquals("test-instance", node.path("instance").asText());
        assertTrue(node.path("host").isTextual());
        assertTrue(node.path("pid").isNumber(), "pid must be numeric");
        assertTrue(node.path("ts").asText().endsWith("Z"));
        assertTrue(node.path("thread").isTextual());
        assertEquals("test.event", node.path("event").asText());
        assertEquals("system", node.path("type").asText());
        assertEquals("42", node.path("order_id").asText());
        assertTrue(node.path("order_id").isTextual(), "order_id must be a string");
        assertTrue(node.path("message").isTextual());
    }


    @Test
    void requestIdAndSensitiveFieldsAreHandled() throws Exception {
        Path directory = Files.createTempDirectory("quantlink-logging-redact-test");
        System.setProperty("LOG_DIR", directory.toString());

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.reset();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(getClass().getResource("/logback-test.xml"));

        try {
            LoggingContext.install("test-service", "test-instance");
            MDC.put("requestId", "req-123");
            Logger log = context.getLogger("test");
            log.info("secret test", QuantLinkLog.event("test.order.event", Map.of(
                "password", "plain",
                "auth_code", "auth",
                "app_id", "app",
                "secret", "s",
                "token", "t",
                "order_id", "42")));
        } finally {
            MDC.remove("requestId");
            context.stop();
            System.clearProperty("LOG_DIR");
        }

        JsonNode node = new ObjectMapper().readTree(
            Files.readAllLines(directory.resolve("test.log")).get(0));
        assertEquals("req-123", node.path("request_id").asText());
        assertEquals("order", node.path("type").asText());
        assertEquals("***", node.path("password").asText());
        assertEquals("***", node.path("auth_code").asText());
        assertEquals("***", node.path("app_id").asText());
        assertEquals("***", node.path("secret").asText());
        assertEquals("***", node.path("token").asText());
        assertEquals("42", node.path("order_id").asText());
    }


    @Test
    void frameworkLogsGetDefaultEventAndType() throws Exception {
        Path directory = Files.createTempDirectory("quantlink-logging-framework-test");
        System.setProperty("LOG_DIR", directory.toString());

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.reset();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(getClass().getResource("/logback-test.xml"));

        try {
            LoggingContext.install("test-service", "test-instance");
            context.getLogger("org.springframework.boot").info("framework message");
        } finally {
            context.stop();
            System.clearProperty("LOG_DIR");
        }

        JsonNode node = new ObjectMapper().readTree(
            Files.readAllLines(directory.resolve("test.log")).get(0));
        assertEquals("fin.system.framework", node.path("event").asText());
        assertEquals("system", node.path("type").asText());
        assertEquals("framework message", node.path("message").asText());
    }

    @Test
    void classifiesByDottedSegmentNotJustComponentPrefix() {
        // fasttrade/simvenue events must not fall through to system
        assertEquals("transport", typeOf("fasttrade.transport.send_result"));
        assertEquals("session", typeOf("fasttrade.access.session_started"));
        assertEquals("transport", typeOf("ors.transport.malformed_frame"));
        assertEquals("market_data", typeOf("fin.control.market_data.tick"));
        assertEquals("system", typeOf("test.event"));
    }

    private static String typeOf(String event) {
        return QuantLinkLog.typeOfForTest(event);
    }
}
