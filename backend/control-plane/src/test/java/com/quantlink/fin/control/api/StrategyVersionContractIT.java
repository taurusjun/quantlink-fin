package com.quantlink.fin.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.runner.DeploymentConfigLoader;
import com.quantlink.fin.runner.RunnerConfig;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test across the write and read paths.
 *
 * <p>The old bug: the version API wrote {@code strategy_versions} while the
 * runner read {@code strategies.config_json}, so "update version" changed
 * nothing. This test performs the API write with the real mapper, then loads the
 * deployment with the runner's own {@link DeploymentConfigLoader} and asserts
 * the runner sees the new value. It also asserts rollback returns the old one.</p>
 *
 * <p>Requires a migrated scratch database (see
 * {@code tools/testing/prepare-contract-db.sh}); skipped otherwise.</p>
 */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class StrategyVersionContractIT {
    private static final String STRATEGY_ID = "IT-CONTRACT-VERSION";
    private static final String INVALID_STRATEGY_ID = "IT-CONTRACT-BAD";
    private static final String FORK_SOURCE_ID = "IT-CONTRACT-FORK-SRC";
    private static final String FORK_TARGET_ID = "IT-CONTRACT-FORK-DST";
    private static final String SOURCE_INDICATOR = "IT-CONTRACT-FORK-SRC-pair_spread-1";
    private static final long DEPLOYMENT_ID = 990002L;
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String url;
    private static String user;
    private static String password;
    private static Connection connection;
    private static SqlSession session;
    private static StrategyCenterMapper mapper;
    private static StrategyCenterController controller;

    @BeforeAll
    static void prepare() throws Exception {
        url = System.getenv("QF_IT_DB_URL");
        user = System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name"));
        password = System.getenv().getOrDefault("QF_IT_DB_PASSWORD", "");
        System.setProperty("QF_DB_URL", url);
        System.setProperty("QF_DB_USER", user);
        System.setProperty("QF_DB_PASSWORD", password);

        connection = DriverManager.getConnection(url, user, password);
        cleanup();
        seed();

        PooledDataSource dataSource = new PooledDataSource(
            "org.postgresql.Driver", url, user, password);
        Configuration configuration = new Configuration(new Environment(
            "contract", new JdbcTransactionFactory(), dataSource));
        for (String resource : List.of("mapper/StrategyCenterMapper.xml", "mapper/AuditMapper.xml")) {
            try (InputStream in = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(in, configuration, resource,
                    configuration.getSqlFragments()).parse();
            }
        }
        // XMLMapperBuilder binds the mapper interface for each namespace.
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(StrategyCenterMapper.class);
        AuditMapper audit = session.getMapper(AuditMapper.class);
        controller = new StrategyCenterController(mapper, null, null, audit, null);
    }

    @AfterAll
    static void teardown() throws Exception {
        if (session != null) session.close();
        if (connection != null) {
            cleanup();
            connection.close();
        }
        System.clearProperty("QF_DB_URL");
        System.clearProperty("QF_DB_USER");
        System.clearProperty("QF_DB_PASSWORD");
    }

    @Test
    void versionApiWritesAFullSnapshotAndTheRunnerLoadsIt() throws Exception {
        controller.version(STRATEGY_ID, Map.of(
            "version", "v2",
            "config", "{\"optionId\":\"au2612C920\",\"strike\":925}",
            "changeNote", "contract test"), new UsernamePasswordAuthenticationToken(
                "it_admin", "n/a", List.of()));

        // Write path: the version row is a complete snapshot, not a lone patch.
        JsonNode snapshot = JSON.readTree(versionConfig("v2"));
        assertEquals("au2612C920", snapshot.path("optionId").asText());
        assertEquals(925, snapshot.path("strike").asInt());
        assertEquals("au2612", snapshot.path("underlying").asText());

        // Effective config (what the UI and detail API read) follows the version.
        JsonNode effective = JSON.readTree(String.valueOf(
            mapper.findStrategy(STRATEGY_ID).get("config_json")));
        assertEquals("au2612C920", effective.path("optionId").asText());
        assertEquals("v2", mapper.findStrategy(STRATEGY_ID).get("current_version"));

        // Read path: the runner resolves the pinned version snapshot.
        RunnerConfig config = DeploymentConfigLoader.load(DEPLOYMENT_ID);
        assertEquals("au2612C920", config.get("optionId", ""));
        assertEquals("v2", config.get("version", ""));

        // Rollback: pinning the old version must change what the runner loads.
        pinVersion("v1");
        RunnerConfig rolledBack = DeploymentConfigLoader.load(DEPLOYMENT_ID);
        assertEquals("au2612C900", rolledBack.get("optionId", ""));
        assertEquals("v1", rolledBack.get("version", ""));
        pinVersion("v2");
    }

    @Test
    void forkRewritesIndicatorsToTheCopysOwnDefinitions() throws Exception {
        Map<String, Object> result = controller.fork(FORK_SOURCE_ID,
            Map.of("newId", FORK_TARGET_ID, "name", "it fork"),
            new UsernamePasswordAuthenticationToken("it_admin", "n/a", List.of()));
        assertEquals(FORK_TARGET_ID, result.get("strategyId"));

        Map<String, Object> target = mapper.findStrategy(FORK_TARGET_ID);
        JsonNode config = JSON.readTree(String.valueOf(target.get("config_json")));
        String copyIndicator = config.path("indicators").get(0).asText();
        assertEquals(FORK_TARGET_ID + "-pair_spread-1", copyIndicator);
        assertEquals(FORK_TARGET_ID, mapper.indicatorOwner(copyIndicator));
        assertTrue(!copyIndicator.equals(SOURCE_INDICATOR));

        // The version snapshot the runner reads must carry the same remapped id.
        JsonNode versionConfig = JSON.readTree(versionConfigOf(FORK_TARGET_ID, "v0.1.0"));
        assertEquals(copyIndicator, versionConfig.path("indicators").get(0).asText());
    }

    @Test
    void versionApiRejectsAnIndicatorOwnedByAnotherStrategy() {
        org.springframework.web.server.ResponseStatusException error =
            org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> controller.version(STRATEGY_ID, Map.of(
                    "version", "v-foreign",
                    "config", "{\"indicators\":[\"" + SOURCE_INDICATOR + "\"]}"),
                    new UsernamePasswordAuthenticationToken("it_admin", "n/a", List.of())));
        assertEquals(400, error.getStatusCode().value());
        assertTrue(String.valueOf(error.getReason()).contains("not owned"));
    }

    @Test
    void versionApiRejectsConfigTheRunnerCannotStart() throws Exception {
        org.springframework.web.server.ResponseStatusException error =
            org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> controller.version(INVALID_STRATEGY_ID, Map.of(
                    "version", "v2",
                    "config", "{\"strike\":925}"), new UsernamePasswordAuthenticationToken(
                        "it_admin", "n/a", List.of())));
        assertEquals(400, error.getStatusCode().value());
        assertTrue(String.valueOf(error.getReason()).contains("optionId"));
        // Nothing is persisted when validation fails.
        assertEquals(0, countVersions(INVALID_STRATEGY_ID));
    }

    @Test
    void versionTableRejectsDuplicateVersionNumbers() throws Exception {
        String sql = "INSERT INTO strategy_versions (strategy_id, version, config_json, created_by) "
            + "VALUES (?, 'v-dup', '{}'::jsonb, 'it')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, STRATEGY_ID);
            statement.executeUpdate();
        }
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, STRATEGY_ID);
            assertTrue(throwsUniqueViolation(statement), "duplicate (strategy_id, version) must fail");
        } finally {
            try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM strategy_versions WHERE strategy_id = ? AND version = 'v-dup'")) {
                statement.setString(1, STRATEGY_ID);
                statement.executeUpdate();
            }
        }
    }

    private static boolean throwsUniqueViolation(PreparedStatement statement) {
        try {
            statement.executeUpdate();
            return false;
        } catch (java.sql.SQLException ex) {
            return "23505".equals(ex.getSQLState());
        }
    }

    private static void seed() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO users (username, password_hash, role, active) "
                + "VALUES ('it_admin', 'x', 'admin', TRUE)");
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type, config_json) "
                + "VALUES ('" + STRATEGY_ID + "', 'it contract', 'option_quoting', "
                + "'{\"underlying\":\"au2612\",\"strike\":900}'::jsonb)");
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type, config_json) "
                + "VALUES ('" + INVALID_STRATEGY_ID + "', 'it invalid', 'option_quoting', "
                + "'{\"underlying\":\"au2612\"}'::jsonb)");
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type, config_json) "
                + "VALUES ('" + FORK_SOURCE_ID + "', 'it fork source', 'futures_pair', "
                + "'{\"leg1\":\"ag2612\",\"leg2\":\"au2612\","
                + "\"indicators\":[\"" + SOURCE_INDICATOR + "\"]}'::jsonb)");
            statement.executeUpdate("INSERT INTO strategy_versions "
                + "(strategy_id, version, config_json, created_by) VALUES "
                + "('" + FORK_SOURCE_ID + "', 'v0.1.0', "
                + "'{\"leg1\":\"ag2612\",\"leg2\":\"au2612\","
                + "\"indicators\":[\"" + SOURCE_INDICATOR + "\"]}'::jsonb, 'it')");
            statement.executeUpdate("UPDATE strategies SET current_version = 'v0.1.0' "
                + "WHERE id = '" + FORK_SOURCE_ID + "'");
            statement.executeUpdate("INSERT INTO indicator_defs "
                + "(id, name, indicator_type, symbol, strategy_id) VALUES "
                + "('" + SOURCE_INDICATOR + "', 'spread', 'PAIR_SPREAD', 'au2612', "
                + "'" + FORK_SOURCE_ID + "')");
            statement.executeUpdate("INSERT INTO strategy_versions "
                + "(strategy_id, version, config_json, created_by) VALUES "
                + "('" + STRATEGY_ID + "', 'v1', "
                + "'{\"underlying\":\"au2612\",\"optionId\":\"au2612C900\",\"strike\":900}'::jsonb, 'it')");
            statement.executeUpdate("UPDATE strategies SET current_version = 'v1' "
                + "WHERE id = '" + STRATEGY_ID + "'");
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
            statement.executeUpdate("INSERT INTO strategy_deployments (deployment_id, strategy_id, "
                + "strategy_version, config_hash, target_agent_id, account_id, generation, "
                + "desired_state, actual_state, status, requested_by, target_ors_id) VALUES "
                + "(" + DEPLOYMENT_ID + ", '" + STRATEGY_ID + "', 'v2', 'it', 'IT-AGENT', "
                + "'IT-ACCOUNT', 2, 'RUNNING', 'RUNNING', 'ACTIVE', 'it', 'IT-ORS')");
        }
    }

    private static void cleanup() throws Exception {
        if (connection == null) return;
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM strategy_deployments WHERE deployment_id = " + DEPLOYMENT_ID);
            statement.executeUpdate("DELETE FROM strategy_versions WHERE strategy_id = '" + STRATEGY_ID + "'");
            statement.executeUpdate("DELETE FROM strategy_versions WHERE strategy_id IN ('"
                + FORK_TARGET_ID + "', '" + FORK_SOURCE_ID + "')");
            statement.executeUpdate("DELETE FROM indicator_defs WHERE strategy_id IN ('"
                + FORK_TARGET_ID + "', '" + FORK_SOURCE_ID + "')");
            statement.executeUpdate("DELETE FROM strategies WHERE id IN ('"
                + FORK_TARGET_ID + "', '" + FORK_SOURCE_ID + "')");
            statement.executeUpdate("DELETE FROM strategy_versions WHERE strategy_id = '" + INVALID_STRATEGY_ID + "'");
            statement.executeUpdate("DELETE FROM strategies WHERE id = '" + INVALID_STRATEGY_ID + "'");
            statement.executeUpdate("DELETE FROM strategies WHERE id = '" + STRATEGY_ID + "'");
            statement.executeUpdate("DELETE FROM users WHERE username = 'it_admin'");
            statement.executeUpdate("DELETE FROM ors_instances WHERE ors_id = 'IT-ORS'");
            statement.executeUpdate("DELETE FROM runtime_agents WHERE agent_id = 'IT-AGENT'");
            statement.executeUpdate("DELETE FROM accounts WHERE id = 'IT-ACCOUNT'");
            statement.executeUpdate("DELETE FROM venue_configs WHERE id = 'IT-VENUE'");
        }
    }

    private static int countVersions(String strategyId) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT count(*) FROM strategy_versions WHERE strategy_id = ?")) {
            statement.setString(1, strategyId);
            try (java.sql.ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static String versionConfigOf(String strategyId, String version) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT config_json::text FROM strategy_versions WHERE strategy_id = ? AND version = ?")) {
            statement.setString(1, strategyId);
            statement.setString(2, version);
            try (java.sql.ResultSet rows = statement.executeQuery()) {
                assertTrue(rows.next(), "version not found: " + strategyId + "/" + version);
                return rows.getString(1);
            }
        }
    }

    private static String versionConfig(String version) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT config_json::text FROM strategy_versions WHERE strategy_id = ? AND version = ?")) {
            statement.setString(1, STRATEGY_ID);
            statement.setString(2, version);
            try (java.sql.ResultSet rows = statement.executeQuery()) {
                assertTrue(rows.next(), "version not found: " + version);
                return rows.getString(1);
            }
        }
    }

    private static void pinVersion(String version) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
            "UPDATE strategy_deployments SET strategy_version = ? WHERE deployment_id = ?")) {
            statement.setString(1, version);
            statement.setLong(2, DEPLOYMENT_ID);
            statement.executeUpdate();
        }
    }
}
