package com.quantlink.fin.control.ledger;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class SchemaIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES =
        new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String BOOK = "00000000-0000-0000-0000-0000000000a1";
    private static boolean schemaReady;

    @Test
    void tradePrimaryKeyAndPositionDirectionsAreEnforcedByPostgres() throws Exception {
        try (Connection connection = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            ensureSchema(connection);

            String[] statements = {
                "INSERT INTO accounts (id, name) VALUES ('A1', 'account 1')",
                // every order and trade belongs to a book (t051)
                "INSERT INTO books (book_id, book_type, account_id, display_name) "
                    + "VALUES ('" + BOOK + "', 'MANUAL', 'A1', 'A1 manual')",
                "INSERT INTO instruments (id, exchange, product, instrument_type, tick_size) "
                    + "VALUES ('ag2612', 'SHFE', 'ag', 'FUTURE', 1)",
                "INSERT INTO orders (client_order_id, account_id, book_id, counterparty_id, exchange, "
                    + "instrument_id, side, price, qty, trading_day) "
                    + "VALUES (1, 'A1', '" + BOOK + "', 'SIMVENUE', 'SHFE', 'ag2612', 'B', 100, 1, "
                    + "'2026-11-09')",
                "INSERT INTO trades (trade_id, account_id, book_id, counterparty_id, exchange, "
                    + "trading_day, client_order_id, instrument_id, side, price, qty) "
                    + "VALUES ('T1', 'A1', '" + BOOK + "', 'SIMVENUE', 'SHFE', '2026-11-09', 1, "
                    + "'ag2612', 'B', 100, 1)",
                "INSERT INTO trades (trade_id, account_id, book_id, counterparty_id, exchange, "
                    + "trading_day, client_order_id, instrument_id, side, price, qty) "
                    + "VALUES ('T1', 'A1', '" + BOOK + "', 'SIMVENUE', 'SHFE', '2026-11-10', 1, "
                    + "'ag2612', 'B', 101, 1) "
                    + "ON CONFLICT (account_id, trading_day, trade_id) DO NOTHING",
                "INSERT INTO positions (account_id, instrument_id, long_qty, short_qty, "
                    + "today_long, today_short, yesterday_long, yesterday_short, "
                    + "avg_price, long_avg_price, short_avg_price) "
                    + "VALUES ('A1', 'ag2612', 2, 1, 1, 1, 1, 0, 100, 100, 110) "
                    + "ON CONFLICT (account_id, instrument_id) DO NOTHING"
            };
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
            }

            try (Statement statement = connection.createStatement();
                 ResultSet trades = statement.executeQuery(
                     "SELECT count(*) FROM trades WHERE account_id = 'A1'")) {
                trades.next();
                assertEquals(2, trades.getInt(1));
            }
            try (Statement statement = connection.createStatement();
                 ResultSet position = statement.executeQuery(
                     "SELECT long_qty, short_qty, long_avg_price, short_avg_price "
                         + "FROM positions WHERE account_id = 'A1'")) {
                position.next();
                assertEquals(2, position.getInt("long_qty"));
                assertEquals(1, position.getInt("short_qty"));
                assertEquals(100.0, position.getDouble("long_avg_price"), 1e-9);
                assertEquals(110.0, position.getDouble("short_avg_price"), 1e-9);
            }
        }
    }

    @Test
    void strategyVersionsAreUniquePerStrategy() throws Exception {
        try (Connection connection = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            ensureSchema(connection);
            try (Statement statement = connection.createStatement()) {
                statement.execute("INSERT INTO strategies (id, name, strategy_type) "
                    + "VALUES ('S1', 'schema test', 'option_quoting')");
                statement.execute("INSERT INTO strategy_versions "
                    + "(strategy_id, version, config_json, created_by) "
                    + "VALUES ('S1', 'v1', '{}'::jsonb, 'test')");
                assertThrows(SQLException.class, () -> statement.execute(
                    "INSERT INTO strategy_versions "
                        + "(strategy_id, version, config_json, created_by) "
                        + "VALUES ('S1', 'v1', '{}'::jsonb, 'test')"));
            }
        }
    }

    /**
     * Applies the baseline plus the V2 migrations that the production schema
     * needs. Without these the strategy center tables do not exist in the test
     * database, which is how the version/config mismatch escaped review.
     *
     * <p>Each file goes to the server whole, as psql sends it: the server
     * parses dollar-quoted function bodies ({@code $audit$ ... $audit$}),
     * which a client-side split on semicolons cuts in half.</p>
     */
    private static void ensureSchema(Connection connection) throws IOException, SQLException {
        if (schemaReady) return;
        Path root = Path.of("../../tools/db");
        if (!Files.isDirectory(root)) root = Path.of("tools/db");
        List<Path> scripts = new ArrayList<>();
        scripts.add(root.resolve("schema-shadow.sql"));
        for (String name : new String[] {
            "t046-strategy-center-v2-safe",
            "t050-trade-dlq", "t051-book-id-unify", "t053-position-ledger",
            "t054-fee-offset-model", "t055-version-config-snapshot",
            "t057-alert-reason-code", "t071-risk-thresholds"}) {
            scripts.add(root.resolve("migrate-" + name + ".sql"));
        }
        try (Statement statement = connection.createStatement()) {
            for (Path script : scripts) {
                statement.execute(Files.readString(script, StandardCharsets.UTF_8));
            }
        }
        schemaReady = true;
    }
}
