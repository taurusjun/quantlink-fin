package com.quantlink.fin.runner;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the read path: a deployment runs the config snapshot of the
 * version it pins, and moving it back to an older version changes the config the
 * runner loads.
 *
 * <p>The write path (version API) stores a complete snapshot; this test proves
 * the runner resolves the snapshot instead of the strategy's creation template.
 * Skipped unless a migrated scratch database is provided:</p>
 *
 * <pre>
 * QF_IT_DB_URL=jdbc:postgresql://127.0.0.1:5432/qf_it_config \
 * QF_IT_DB_USER=$(whoami) QF_IT_DB_PASSWORD= \
 * ./gradlew :backend:runtime-runner:test --tests '*DeploymentVersionConfigIT*'
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class DeploymentVersionConfigIT {
    private static final String STRATEGY_ID = "IT-VERSION-CONFIG";

    private static Connection connection;

    @BeforeAll
    static void prepare() throws Exception {
        // The developer shell exports ALL_PROXY; Gradle propagates a SOCKS proxy
        // into the test JVM, which breaks localhost JDBC connections.
        System.clearProperty("socksProxyHost");
        System.clearProperty("socksProxyPort");
        String url = System.getenv("QF_IT_DB_URL");
        String user = System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name"));
        String password = System.getenv().getOrDefault("QF_IT_DB_PASSWORD", "");
        connection = DriverManager.getConnection(url, user, password);
        System.setProperty("QF_DB_URL", url);
        System.setProperty("QF_DB_USER", user);
        System.setProperty("QF_DB_PASSWORD", password);

        deleteRows();
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type, config_json) "
                + "VALUES ('" + STRATEGY_ID + "', 'it version config', 'option_quoting', "
                + "'{\"underlying\":\"au2612\",\"strike\":920}'::jsonb)");
            statement.executeUpdate("INSERT INTO strategy_versions "
                + "(strategy_id, version, config_json, created_by) VALUES "
                + "('" + STRATEGY_ID + "', 'v1', "
                + "'{\"underlying\":\"au2612\",\"optionId\":\"au2612C900\"}'::jsonb, 'it'), "
                + "('" + STRATEGY_ID + "', 'v2', "
                + "'{\"underlying\":\"au2612\",\"optionId\":\"au2612C920\"}'::jsonb, 'it')");
            statement.executeUpdate("INSERT INTO venue_configs (id, name, venue_type) "
                + "VALUES ('IT-RUNNER-VENUE', 'it venue', 'SIM') ON CONFLICT (id) DO NOTHING");
            statement.executeUpdate("INSERT INTO accounts (id, name, venue_id) "
                + "VALUES ('IT-RUNNER-ACCOUNT', 'it account', 'IT-RUNNER-VENUE') ON CONFLICT (id) DO NOTHING");
            statement.executeUpdate("INSERT INTO runtime_agents (agent_id, display_name, hostname) "
                + "VALUES ('IT-RUNNER-AGENT', 'it agent', 'localhost') ON CONFLICT (agent_id) DO NOTHING");
            statement.executeUpdate("INSERT INTO ors_instances (ors_id, agent_id, venue_id, "
                + "account_id, adapter_kind, process_key, status, pid, fencing_token, "
                + "order_channel, order_stream, cancel_channel, cancel_stream, "
                + "update_channel, update_stream, trade_channel, trade_stream, "
                + "md_channel, md_stream, config_hash) VALUES "
                + "('IT-RUNNER-ORS', 'IT-RUNNER-AGENT', 'IT-RUNNER-VENUE', 'IT-RUNNER-ACCOUNT', 'SIM', 'it', 'RUNNING', 1, 7, "
                + "'aeron:ipc', 3140, 'aeron:ipc', 3141, 'aeron:ipc', 3142, "
                + "'aeron:ipc', 3143, 'aeron:ipc', 1001, 'it')");
            statement.executeUpdate("INSERT INTO strategy_deployments (deployment_id, strategy_id, "
                + "strategy_version, config_hash, target_agent_id, account_id, generation, "
                + "desired_state, actual_state, status, requested_by, target_ors_id) VALUES "
                + "(990001, '" + STRATEGY_ID + "', 'v2', 'it', 'IT-RUNNER-AGENT', 'IT-RUNNER-ACCOUNT', 2, "
                + "'RUNNING', 'RUNNING', 'ACTIVE', 'it', 'IT-RUNNER-ORS')");
        }
    }

    @AfterAll
    static void cleanup() throws Exception {
        if (connection == null) return;
        deleteRows();
        connection.close();
    }

    private static void deleteRows() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM strategy_deployments WHERE deployment_id = 990001");
            statement.executeUpdate("DELETE FROM strategy_versions WHERE strategy_id = '" + STRATEGY_ID + "'");
            statement.executeUpdate("DELETE FROM strategies WHERE id = '" + STRATEGY_ID + "'");
            statement.executeUpdate("DELETE FROM ors_instances WHERE ors_id = 'IT-RUNNER-ORS'");
            statement.executeUpdate("DELETE FROM runtime_agents WHERE agent_id = 'IT-RUNNER-AGENT'");
            statement.executeUpdate("DELETE FROM accounts WHERE id = 'IT-RUNNER-ACCOUNT'");
            statement.executeUpdate("DELETE FROM venue_configs WHERE id = 'IT-RUNNER-VENUE'");
        }
    }

    @Test
    void deploymentLoadsThePinnedVersionSnapshot() throws Exception {
        RunnerConfig config = DeploymentConfigLoader.load(990001);
        assertEquals("au2612C920", config.get("optionId", ""));
        assertEquals("v2", config.get("version", ""));
    }

    @Test
    void rollbackChangesTheConfigTheRunnerLoads() throws Exception {
        pinVersion("v1");
        try {
            RunnerConfig config = DeploymentConfigLoader.load(990001);
            assertEquals("au2612C900", config.get("optionId", ""));
            assertEquals("v1", config.get("version", ""));
        } finally {
            pinVersion("v2");
        }
    }

    private static void pinVersion(String version) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
            "UPDATE strategy_deployments SET strategy_version = ? WHERE deployment_id = 990001")) {
            statement.setString(1, version);
            statement.executeUpdate();
        }
    }
}
