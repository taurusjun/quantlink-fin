package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyAlertMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Contract test for alert dedupe: the same failure must collapse into one NEW
 * alert even when the message carries a different ageMs.
 */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class StrategyAlertDedupeIT {
    private static final String STRATEGY = "IT-ALERT-DEDUPE";
    private static Connection connection;
    private static SqlSession session;
    private static StrategyAlertController controller;

    @BeforeAll
    static void prepare() throws Exception {
        System.clearProperty("socksProxyHost");
        System.clearProperty("socksProxyPort");
        String url = System.getenv("QF_IT_DB_URL");
        String user = System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name"));
        String password = System.getenv().getOrDefault("QF_IT_DB_PASSWORD", "");
        connection = DriverManager.getConnection(url, user, password);
        cleanup();
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO venue_configs (id, name, venue_type) "
                + "VALUES ('IT-VENUE', 'it venue', 'SIM') ON CONFLICT (id) DO NOTHING");
            statement.executeUpdate("INSERT INTO accounts (id, name, venue_id) "
                + "VALUES ('IT-ACCOUNT', 'it account', 'IT-VENUE') ON CONFLICT (id) DO NOTHING");
            statement.executeUpdate("INSERT INTO runtime_agents (agent_id, display_name, hostname) "
                + "VALUES ('IT-AGENT', 'it agent', 'localhost') ON CONFLICT (agent_id) DO NOTHING");
            statement.executeUpdate("INSERT INTO ors_instances (ors_id, agent_id, venue_id, "
                + "account_id, adapter_kind, process_key, status, pid, fencing_token, "
                + "order_channel, order_stream, cancel_channel, cancel_stream, "
                + "update_channel, update_stream, trade_channel, trade_stream, "
                + "md_channel, md_stream, config_hash) VALUES "
                + "('IT-ORS', 'IT-AGENT', 'IT-VENUE', 'IT-ACCOUNT', 'SIM', 'it', 'RUNNING', 1, 7, "
                + "'aeron:ipc', 3140, 'aeron:ipc', 3141, 'aeron:ipc', 3142, "
                + "'aeron:ipc', 3143, 'aeron:ipc', 1001, 'it')");
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type, config_json) "
                + "VALUES ('" + STRATEGY + "', 'alert dedupe', 'futures_pair', '{}'::jsonb)");
        }

        PooledDataSource dataSource = new PooledDataSource(
            "org.postgresql.Driver", url, user, password);
        Configuration configuration = new Configuration(new Environment(
            "alerts", new JdbcTransactionFactory(), dataSource));
        try (InputStream in = Resources.getResourceAsStream("mapper/StrategyAlertMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/StrategyAlertMapper.xml",
                configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        controller = new StrategyAlertController(session.getMapper(StrategyAlertMapper.class),
            mock(MarketDataBroadcaster.class));
    }

    @AfterAll
    static void teardown() throws Exception {
        if (session != null) session.close();
        if (connection != null) {
            cleanup();
            connection.close();
        }
    }

    @BeforeEach
    void resetAlerts() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(
                "DELETE FROM strategy_alerts WHERE strategy_id = '" + STRATEGY + "'");
        }
    }

    @Test
    void sameCodeWithDifferentAgeIsOneAlert() throws Exception {
        Map<String, Object> first = controller.create(new StrategyAlertController.CreateRequest(
            STRATEGY, "IT-ORS", "ag2612", "B", 100, 1,
            "local risk snapshot is stale; loaded=true ageMs=1200 maxAgeMs=15000",
            "local risk snapshot is stale"));
        Map<String, Object> second = controller.create(new StrategyAlertController.CreateRequest(
            STRATEGY, "IT-ORS", "ag2612", "B", 101, 1,
            "local risk snapshot is stale; loaded=true ageMs=153989 maxAgeMs=15000",
            "local risk snapshot is stale"));

        assertTrue(first.get("alertId") != null);
        assertEquals(true, second.get("duplicate"));
        assertEquals(first.get("alertId"), second.get("alertId"));
        assertEquals(2L, second.get("occurrenceCount"));
        assertEquals(1, alertCount());
    }

    @Test
    void differentCodesCreateNewAlerts() throws Exception {
        controller.create(new StrategyAlertController.CreateRequest(
            STRATEGY, "IT-ORS", "au2612", "S", 200, 1,
            "agent PnL is not available yet", "agent PnL is not available yet"));
        controller.create(new StrategyAlertController.CreateRequest(
            STRATEGY, "IT-ORS", "au2612", "S", 200, 1,
            "order qty exceeds MAX_SIZE: 12", "order qty exceeds MAX_SIZE: #"));
        assertEquals(2, alertCountFor("au2612"));
    }

    private static int alertCount() throws Exception {
        try (Statement statement = connection.createStatement();
             var rows = statement.executeQuery(
                 "SELECT count(*) FROM strategy_alerts WHERE strategy_id = '" + STRATEGY + "'")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static int alertCountFor(String instrument) throws Exception {
        try (var statement = connection.prepareStatement(
            "SELECT count(*) FROM strategy_alerts WHERE strategy_id = ? AND instrument_id = ?")) {
            statement.setString(1, STRATEGY);
            statement.setString(2, instrument);
            try (var rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static void cleanup() throws Exception {
        if (connection == null) return;
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM strategy_alerts WHERE strategy_id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM strategies WHERE id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM ors_instances WHERE ors_id = 'IT-ORS'");
            statement.executeUpdate("DELETE FROM runtime_agents WHERE agent_id = 'IT-AGENT'");
            statement.executeUpdate("DELETE FROM accounts WHERE id = 'IT-ACCOUNT'");
            statement.executeUpdate("DELETE FROM venue_configs WHERE id = 'IT-VENUE'");
        }
    }
}
