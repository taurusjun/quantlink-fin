package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.CentreAdjustmentMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.exceptions.PersistenceException;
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
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The centre-adjustment SQL against the real schema (t068): versions, latest per chain, receipts, timeouts. */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class CentreAdjustmentMapperIT {
    private static final String A = "IT-CADJ-A";
    private static final String B = "IT-CADJ-B";
    private static final String STRATEGY = "IT-CADJ-S1";
    private static Connection connection;
    private static SqlSession session;
    private static CentreAdjustmentMapper mapper;

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("QF_IT_DB_URL");
        String user = System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name"));
        String password = System.getenv().getOrDefault("QF_IT_DB_PASSWORD", "");
        connection = DriverManager.getConnection(url, user, password);
        Configuration configuration = new Configuration(new Environment("cadj", new JdbcTransactionFactory(),
            new PooledDataSource("org.postgresql.Driver", url, user, password)));
        try (InputStream in = Resources.getResourceAsStream("mapper/CentreAdjustmentMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/CentreAdjustmentMapper.xml",
                configuration.getSqlFragments()).parse();
        }
        session = new SqlSessionFactoryBuilder().build(configuration).openSession(true);
        mapper = session.getMapper(CentreAdjustmentMapper.class);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO strategies (id, name, strategy_type) VALUES ('" + STRATEGY
                + "', 'it', 'vol_reversion') ON CONFLICT (id) DO NOTHING");
        }
    }

    @AfterAll
    static void teardown() throws Exception {
        if (session != null) session.close();
        if (connection != null) {
            reset();
            connection.close();
        }
    }

    @BeforeEach
    void clean() throws Exception {
        reset();
    }

    private static void reset() throws Exception {
        try (Statement statement = connection.createStatement()) {
            // events and values go with their instruction (ON DELETE CASCADE)
            statement.executeUpdate("DELETE FROM option_centre_adjustments WHERE chain_id IN ('" + A + "', '" + B + "')");
            statement.executeUpdate("DELETE FROM strategy_leg_control_state WHERE strategy_id = '" + STRATEGY + "'");
        }
    }

    private static void insert(String chain, long revision, String offsets) {
        mapper.insert(chain, revision, offsets, "{\"a\":0.5}", "DAY_CLOSE", LocalDate.of(2026, 12, 21), "r", "t1",
            "req-" + revision, revision - 1);
    }

    @Test
    void versionsAreKeptAndTheLatestIsInForce() {
        assertNull(mapper.latest(A));
        insert(A, 1, "{\"9600\":0.005}");
        insert(A, 2, "{}");
        insert(B, 1, "{\"5000\":-0.01}");
        Map<String, Object> latest = mapper.latest(A);
        assertEquals(2L, ((Number) latest.get("revision")).longValue());
        assertEquals("{}", latest.get("offsets"));
        assertEquals("DAY_CLOSE", latest.get("expiry_kind"));
        assertEquals(2, mapper.history(A, 10).size());
        assertEquals("{\"9600\": 0.005}", mapper.findRevision(A, 1).get("offsets"));

        List<Map<String, Object>> both = mapper.latestOfChains(List.of(A, B, "IT-CADJ-NONE"));
        assertEquals(2, both.size());
        // a revision is taken once
        assertThrows(PersistenceException.class, () -> insert(A, 2, "{}"));
    }

    @Test
    void aPeriodVersionHasNoDayAndADayVersionNeedsOne() {
        mapper.insert(A, 1, "{}", null, "PERIOD", null, "r", "t1", "", 0);
        assertThrows(PersistenceException.class,
            () -> mapper.insert(A, 2, "{}", null, "PERIOD", LocalDate.of(2026, 12, 21), "r", "t1", "", 1));
        assertThrows(PersistenceException.class,
            () -> mapper.insert(A, 2, "{}", null, "DAY_CLOSE", null, "r", "t1", "", 1));
    }

    private static List<String> stages(String chain, long revision) {
        return mapper.eventsOf(chain, List.of(revision)).stream().map(row -> (String) row.get("stage")).toList();
    }

    @Test
    void receiptsAreAppendedOnceAndOnlyForAnInstructionThatExists() {
        insert(A, 1, "{\"9600\":0.005}");
        Instant frame = Instant.parse("2026-12-21T01:05:00Z");
        assertEquals(1, mapper.insertEvent(A, 1, "RECEIVED", "centre-1", null, null, null));
        assertEquals(1, mapper.insertEvent(A, 1, "APPLIED", "centre-1", 42L, frame, null));
        // a retried receipt is stored once
        assertEquals(0, mapper.insertEvent(A, 1, "APPLIED", "centre-1", 42L, frame, null));
        // a receipt about a revision the database does not hold (it was rebuilt) is dropped
        assertEquals(0, mapper.insertEvent(A, 9, "APPLIED", "centre-1", 42L, frame, null));
        assertThrows(PersistenceException.class, () -> mapper.insertEvent(A, 1, "DONE", "centre-1", null, null, null));
        assertEquals(List.of("RECEIVED", "APPLIED"), stages(A, 1));
        Map<String, Object> applied = mapper.eventsOf(A, List.of(1L)).get(1);
        assertEquals(42L, ((Number) applied.get("frame_seq")).longValue());
        assertNotNull(applied.get("frame_time"));
    }

    @Test
    void theValuesAFrameWasPricedWithAreStoredOncePerKind() {
        insert(A, 1, "{\"9600\":0.005,\"9700\":0.004}");
        Instant frame = Instant.parse("2026-12-21T01:05:00Z");
        List<Map<String, Object>> rows = List.of(
            Map.of("strike", 9600.0, "forward", 9526.5, "centreRaw", 0.231, "offset", 0.005,
                "centreAdjusted", 0.236, "thetaC", 0.012),
            Map.of("strike", 9700.0, "forward", 9526.5, "centreRaw", 0.229, "offset", 0.004,
                "centreAdjusted", 0.233, "thetaC", 0.013));
        assertEquals(2, mapper.insertValues(A, 1, "FIRST", 42, frame, rows));
        assertEquals(0, mapper.insertValues(A, 1, "FIRST", 42, frame, rows));
        assertEquals(2, mapper.insertValues(A, 1, "LAST", 97, frame.plusSeconds(3600), rows));
        assertEquals(0, mapper.insertValues(A, 5, "FIRST", 42, frame, rows));
        List<Map<String, Object>> values = mapper.valuesOf(A, 1);
        assertEquals(4, values.size());
        assertEquals("FIRST", values.get(0).get("kind"));
        assertEquals(0.236, ((Number) values.get(0).get("centre_adjusted")).doubleValue(), 1e-12);
        assertEquals(0.005, ((Number) values.get(0).get("offset_iv")).doubleValue(), 1e-12);
    }

    @Test
    void aNewerConfirmationSupersedesOnlyTheRevisionsNeverApplied() {
        insert(A, 1, "{\"9600\":0.005}");
        mapper.insertEvent(A, 1, "APPLIED", "centre-1", 1L, Instant.now(), null);
        insert(A, 2, "{\"9600\":0.006}");
        insert(A, 3, "{\"9600\":0.007}");
        assertEquals(1, mapper.supersedeUnapplied(A, 3));
        assertEquals(0, mapper.supersedeUnapplied(A, 3));
        assertEquals(List.of("APPLIED"), stages(A, 1));
        assertEquals(List.of("SUPERSEDED"), stages(A, 2));
        assertEquals(List.of(), stages(A, 3));
    }

    @Test
    void onlyTheLatestUnappliedRevisionIsOverdueAndOnce() throws Exception {
        insert(A, 1, "{\"9600\":0.005}");
        insert(A, 2, "{\"9600\":0.006}");
        insert(B, 1, "{\"5000\":0.01}");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE option_centre_adjustments SET submitted_at = now() - interval '1 minute' "
                + "WHERE chain_id IN ('" + A + "', '" + B + "')");
        }
        mapper.insertEvent(B, 1, "APPLIED", "centre-1", 1L, Instant.now(), null);
        List<Map<String, Object>> overdue = mapper.overdue(15).stream()
            .filter(row -> A.equals(row.get("chain_id")) || B.equals(row.get("chain_id"))).toList();
        assertEquals(1, overdue.size(), overdue.toString());
        assertEquals(2L, ((Number) overdue.get(0).get("revision")).longValue());
        mapper.insertEvent(A, 2, "TIMEOUT", "control-plane", null, null, "not applied within 15s");
        assertTrue(mapper.overdue(15).stream().noneMatch(row -> A.equals(row.get("chain_id"))));
        assertFalse(mapper.overdue(120).stream().anyMatch(row -> B.equals(row.get("chain_id"))));
    }

    @Test
    void theStrategiesOfAChainAreTheOnesReportingWithTheRevisionEachTook() throws Exception {
        insert(A, 1, "{\"9600\":0.005}");
        insert(A, 2, "{\"9600\":0.006}");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO strategy_leg_control_state (strategy_id, chains, reported_at) "
                + "VALUES ('" + STRATEGY + "', ARRAY['" + A + "'], now())");
        }
        List<Map<String, Object>> strategies = mapper.strategiesOfChain(A, 10);
        assertEquals(1, strategies.size());
        assertEquals(0L, ((Number) strategies.get(0).get("revision")).longValue());
        mapper.insertEvent(A, 1, "STRATEGY_APPLIED", STRATEGY, 7L, Instant.now(), null);
        mapper.insertEvent(A, 2, "STRATEGY_APPLIED", STRATEGY, 8L, Instant.now(), null);
        assertEquals(2L, ((Number) mapper.strategiesOfChain(A, 10).get(0).get("revision")).longValue());
        assertTrue(mapper.strategiesOfChain(B, 10).isEmpty());
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE strategy_leg_control_state SET reported_at = now() - interval '1 minute' "
                + "WHERE strategy_id = '" + STRATEGY + "'");
        }
        // a strategy that stopped reporting is not running (the update went round MyBatis: drop its cache)
        session.clearCache();
        assertTrue(mapper.strategiesOfChain(A, 10).isEmpty());
    }
}
