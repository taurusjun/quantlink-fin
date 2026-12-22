package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The audit_log hash trigger against the real schema (t069): any text a trader can type is audited. */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class AuditHashIT {
    @Test
    void quotesNewlinesAndBackslashesAreHashedAsTheyAre() throws Exception {
        try (Connection connection = DriverManager.getConnection(System.getenv("QF_IT_DB_URL"),
                System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name")),
                System.getenv().getOrDefault("QF_IT_DB_PASSWORD", ""))) {
            connection.setAutoCommit(false);
            // {"reason": "上移\"2vol\"\n a\\b"}
            String payload = "{\"reason\": \"上移\\\"2vol\\\"\\n a\\\\b\"}";
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO audit_log (actor, action, target, payload_json, request_id) "
                        + "VALUES ('it', 'IT_HASH', 'x', ?::jsonb, 'r') "
                        + "RETURNING prev_hash, id::text, payload_json::text, created_at::text, entry_hash")) {
                insert.setString(1, payload);
                try (ResultSet row = insert.executeQuery()) {
                    assertTrue(row.next());
                    String hashed = row.getString(1) + row.getString(2) + "|it|IT_HASH|x|" + row.getString(3)
                        + "|r|" + row.getString(4);
                    assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(hashed.getBytes(StandardCharsets.UTF_8))), row.getString(5));
                }
            } finally {
                connection.rollback();
            }
        }
    }
}
