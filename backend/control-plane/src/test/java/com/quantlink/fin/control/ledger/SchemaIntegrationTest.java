package com.quantlink.fin.control.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers(disabledWithoutDocker = true)
class SchemaIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES =
        new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void tradePrimaryKeyAndPositionDirectionsAreEnforcedByPostgres() throws Exception {
        try (Connection connection = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            Path schema = Path.of("../../tools/db/schema-shadow.sql");
            if (!Files.isRegularFile(schema)) {
                schema = Path.of("tools/db/schema-shadow.sql");
            }
            ScriptUtils.executeSqlScript(connection, new FileSystemResource(schema));

            String[] statements = {
                "INSERT INTO accounts (id, name) VALUES ('A1', 'account 1')",
                "INSERT INTO instruments (id, exchange, product, instrument_type) "
                    + "VALUES ('ag2612', 'SHFE', 'ag', 'FUTURE')",
                "INSERT INTO orders (client_order_id, account_id, instrument_id, "
                    + "side, price, qty, trading_day) "
                    + "VALUES (1, 'A1', 'ag2612', 'B', 100, 1, '2026-11-09')",
                "INSERT INTO trades (trade_id, account_id, trading_day, client_order_id, "
                    + "instrument_id, side, price, qty) "
                    + "VALUES ('T1', 'A1', '2026-11-09', 1, 'ag2612', 'B', 100, 1)",
                "INSERT INTO trades (trade_id, account_id, trading_day, client_order_id, "
                    + "instrument_id, side, price, qty) "
                    + "VALUES ('T1', 'A1', '2026-11-10', 1, 'ag2612', 'B', 101, 1) "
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
}
