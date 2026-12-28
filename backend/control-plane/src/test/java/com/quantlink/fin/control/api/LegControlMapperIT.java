package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.LegControlMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The leg-control SQL against the real schema (t067): revisions, history, receipts, timeouts. */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class LegControlMapperIT {
    private static final String STRATEGY = "IT-LEG-CONTROL";
    private static Connection connection;
    private static SqlSession session;
    private static LegControlMapper mapper;

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("QF_IT_DB_URL");
        String user = System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name"));
        String password = System.getenv().getOrDefault("QF_IT_DB_PASSWORD", "");
        connection = DriverManager.getConnection(url, user, password);
        cleanup();
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type, config_json) "
                + "VALUES ('" + STRATEGY + "', 'leg control', 'vol_reversion', '{}'::jsonb)");
        }
        Configuration configuration = new Configuration(new Environment("legs", new JdbcTransactionFactory(),
            new PooledDataSource("org.postgresql.Driver", url, user, password)));
        try (InputStream in = Resources.getResourceAsStream("mapper/LegControlMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/LegControlMapper.xml",
                configuration.getSqlFragments()).parse();
        }
        session = new SqlSessionFactoryBuilder().build(configuration).openSession(true);
        mapper = session.getMapper(LegControlMapper.class);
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
    void reset() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM strategy_leg_control_history WHERE strategy_id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM strategy_leg_controls WHERE strategy_id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM strategy_leg_control_state WHERE strategy_id = '" + STRATEGY + "'");
        }
    }

    private static void cleanup() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM strategy_leg_control_history WHERE strategy_id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM strategy_leg_controls WHERE strategy_id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM strategy_leg_control_state WHERE strategy_id = '" + STRATEGY + "'");
            statement.executeUpdate("DELETE FROM strategies WHERE id = '" + STRATEGY + "'");
        }
    }

    private static void write(long revision, String instrument, String mode, Integer maxLots) {
        mapper.upsertControl(STRATEGY, instrument, mode, maxLots, null, 1.0, revision, "it", "trader01");
        mapper.insertHistory(STRATEGY, revision, instrument, null,
            "{\"mode\":\"" + mode + "\"}", "it", "trader01", "req-" + revision);
    }

    @Test
    void revisionsCountUpAndTheCurrentRowFollowsTheLatest() {
        assertEquals(1L, mapper.nextRevision(STRATEGY));
        write(1, "pl2612P8800", "HALT", null);
        assertEquals(2L, mapper.nextRevision(STRATEGY));
        write(2, "pl2612P8800", "ACTIVE", 2);
        List<Map<String, Object>> controls = mapper.listControls(STRATEGY);
        assertEquals(1, controls.size());
        assertEquals("ACTIVE", controls.get(0).get("mode"));
        assertEquals(2, ((Number) controls.get(0).get("max_lots")).intValue());
        assertEquals(2, mapper.history(STRATEGY, null, 10).size());
        assertEquals(2L, ((Number) mapper.history(STRATEGY, "pl2612P8800", 10).get(0).get("revision")).longValue());
    }

    @Test
    void receiptsMarkReceivedAppliedAndRejectedAndNeverMoveBack() {
        mapper.nextRevision(STRATEGY);
        write(1, "pl2612P8800", "HALT", null);
        mapper.nextRevision(STRATEGY);
        write(2, "pl2612C11200", "ACTIVE", 1);

        mapper.report(STRATEGY, 2, 2, "ORS1", "pl2612,ag2702", "[{\"instrumentId\":\"pl2612P8800\"}]", "[]");
        mapper.markRejected(STRATEGY, 2, "pl2612C11200", "not in a configured chain");
        mapper.markReceived(STRATEGY, 2);
        mapper.markApplied(STRATEGY, 2);
        Map<String, Map<String, Object>> byId = Map.of(
            "pl2612P8800", mapper.history(STRATEGY, "pl2612P8800", 1).get(0),
            "pl2612C11200", mapper.history(STRATEGY, "pl2612C11200", 1).get(0));
        assertNotNull(byId.get("pl2612P8800").get("applied_at"));
        assertNull(byId.get("pl2612C11200").get("applied_at"));
        assertEquals("not in a configured chain", byId.get("pl2612C11200").get("rejected_reason"));

        // a late receipt of an older revision does not roll the state back
        mapper.report(STRATEGY, 1, 1, "ORS1", "pl2612", "[]",
            "[{\"chainId\": \"pl2612\"}]");
        Map<String, Object> state = mapper.findState(STRATEGY);
        assertEquals(2L, ((Number) state.get("applied_revision")).longValue());
        assertEquals(1, mapper.statesOfChain("pl2612").size());
        assertEquals(0, mapper.statesOfChain("ag2702").size());
        assertEquals("[{\"chainId\": \"pl2612\"}]", state.get("pnl"));
        assertEquals("ORS1", state.get("ors_id"));
    }

    @Test
    void anUnappliedChangeTimesOutOnce() throws Exception {
        mapper.nextRevision(STRATEGY);
        write(1, "pl2612P8800", "HALT", null);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE strategy_leg_control_history SET submitted_at = now() - interval '1 minute' "
                + "WHERE strategy_id = '" + STRATEGY + "'");
        }
        List<Map<String, Object>> overdue = mapper.overdue(15).stream()
            .filter(row -> STRATEGY.equals(row.get("strategy_id"))).toList();
        assertEquals(1, overdue.size());
        assertEquals(1, mapper.markTimeout(((Number) overdue.get(0).get("id")).longValue()));
        assertEquals(0, mapper.overdue(15).stream().filter(row -> STRATEGY.equals(row.get("strategy_id"))).count());
    }

    @Test
    void fillVolsAreWrittenTogetherAndAFillReportedAgainKeepsItsFirst() throws Exception {
        mapper.recordFills(STRATEGY, List.of(
            new LegControlController.FillIv("A1", "t1", 1L, 0.21), new LegControlController.FillIv("A1", "t2", 2L, 0.22)));
        mapper.recordFills(STRATEGY, List.of(new LegControlController.FillIv("A1", "t1", 1L, 0.99)));
        try (Statement statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT count(*), max(iv) FROM option_fill_iv WHERE strategy_id = '"
                 + STRATEGY + "'")) {
            rows.next();
            assertEquals(2, rows.getInt(1));
            assertEquals(0.22, rows.getDouble(2), 1e-12);
        } finally {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM option_fill_iv WHERE strategy_id = '" + STRATEGY + "'");
            }
        }
    }
}
