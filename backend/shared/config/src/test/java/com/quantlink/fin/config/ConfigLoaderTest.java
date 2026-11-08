package com.quantlink.fin.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigLoaderTest {
    @TempDir
    Path dir;

    @Test
    void loadsProfileEnvAndRedactsSecrets() throws Exception {
        Path secret = dir.resolve("pg.password");
        Files.writeString(secret, "top-secret\n");
        Path base = dir.resolve("app.yml");
        Files.writeString(base, """
            strategy:
              id: TEST-STRAT-PAIR-01
              type: futures_pair
              ors_id: ors-simlocal-001
            runtime:
              poll_millis: 500
            database:
              url: jdbc:postgresql://127.0.0.1/db
              password: secret-file:%s
            aeron:
              dir: /var/lib/quantlink-fin/aeron
              md_stream: 1001
            """.formatted(secret));
        Files.writeString(dir.resolve("app-test.yml"), """
            runtime:
              poll_millis: 1000
            """);

        ConfigDocument document = ConfigLoader.load(base, "test",
            Map.of("QF_RUNTIME__POLL_MILLIS", "7"));

        assertEquals("TEST-STRAT-PAIR-01", document.requireString("strategy.id"));
        assertEquals(7, document.getInt("runtime.poll_millis", 0));
        assertEquals("top-secret", document.getString("database.password", ""));
        assertTrue(document.secretPaths().contains("database.password"));
        String redacted = document.toRedactedYaml();
        assertFalse(redacted.contains("top-secret"));
        assertTrue(redacted.contains("jdbc:postgresql://127.0.0.1/db"));
    }

    @Test
    void validatesRequiredPath() throws Exception {
        Path schema = dir.resolve("schema.json");
        Files.writeString(schema, """
            {
              "type": "object",
              "required": ["strategy"],
              "properties": {
                "strategy": {
                  "type": "object",
                  "required": ["id", "type"],
                  "properties": {
                    "id": {"type": "string"},
                    "type": {"type": "string"}
                  }
                }
              }
            }
            """);
        Path base = dir.resolve("bad.yml");
        Files.writeString(base, """
            strategy:
              type: futures_pair
            """);
        ConfigException ex = assertThrows(ConfigException.class,
            () -> ConfigLoader.validate(ConfigLoader.load(base, "test", Map.of()), schema));
        assertEquals("strategy.id", ex.path());
    }

    @Test
    void rejectsWrongTypeWithPath() throws Exception {
        Path schema = dir.resolve("schema.json");
        Files.writeString(schema, """
            {
              "type": "object",
              "properties": {
                "runtime": {
                  "type": "object",
                  "properties": {
                    "poll_millis": {"type": "integer", "minimum": 1}
                  }
                }
              }
            }
            """);
        Path base = dir.resolve("bad-type.yml");
        Files.writeString(base, """
            runtime:
              poll_millis: fast
            """);
        ConfigException ex = assertThrows(ConfigException.class,
            () -> ConfigLoader.validate(ConfigLoader.load(base, "test", Map.of()), schema));
        assertEquals("runtime.poll_millis", ex.path());
    }

    @Test
    void missingSecretFileFailsWithPath() throws Exception {
        Path base = dir.resolve("missing-secret.yml");
        Files.writeString(base, """
            database:
              password: secret-file:/does/not/exist
            """);
        ConfigException ex = assertThrows(ConfigException.class,
            () -> ConfigLoader.load(base, "test", Map.of()));
        assertEquals("database.password", ex.path());
    }

    @Test
    void profileOverlayIsolated() throws Exception {
        Path base = dir.resolve("app.yml");
        Files.writeString(base, """
            runtime:
              poll_millis: 500
            """);
        Files.writeString(dir.resolve("app-prod.yml"), """
            runtime:
              poll_millis: 5
            """);
        assertEquals(500, ConfigLoader.load(base, "test", Map.of())
            .getInt("runtime.poll_millis", 0));
        assertEquals(5, ConfigLoader.load(base, "prod", Map.of())
            .getInt("runtime.poll_millis", 0));
    }
}
