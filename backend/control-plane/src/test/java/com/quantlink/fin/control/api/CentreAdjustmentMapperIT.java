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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The centre-adjustment SQL against the real schema (t068): versions, latest per chain, receipts, timeouts. */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class CentreAdjustmentMapperIT {
    private static final String A = "IT-CADJ-A";
    private static final String B = "IT-CADJ-B";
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
            statement.executeUpdate("DELETE FROM option_centre_adjustments WHERE chain_id IN ('" + A + "', '" + B + "')");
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

    @Test
    void receiptsAndTimeoutsMarkOnce() throws Exception {
        insert(A, 1, "{\"9600\":0.005}");
        insert(A, 2, "{\"9600\":0.006}");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE option_centre_adjustments SET submitted_at = now() - interval '1 minute' "
                + "WHERE chain_id = '" + A + "'");
        }
        // only the latest revision of a chain can be overdue
        List<Map<String, Object>> overdue = mapper.overdue(15);
        assertTrue(overdue.stream().allMatch(row -> !A.equals(row.get("chain_id"))
            || ((Number) row.get("revision")).longValue() == 2), overdue.toString());
        long id = overdue.stream().filter(row -> A.equals(row.get("chain_id"))).map(row -> ((Number) row.get("id")).longValue())
            .findFirst().orElseThrow();
        assertEquals(1, mapper.markTimeout(id));
        assertEquals(0, mapper.markTimeout(id));
        assertTrue(mapper.overdue(15).stream().noneMatch(row -> A.equals(row.get("chain_id"))));

        assertEquals(1, mapper.markApplied(A, 2));
        assertEquals(0, mapper.markApplied(A, 2));
        assertNotNull(mapper.latest(A).get("applied_at"));
        assertEquals(1, mapper.markExpired(A, 2));
        assertNotNull(mapper.latest(A).get("expired_at"));
    }
}
