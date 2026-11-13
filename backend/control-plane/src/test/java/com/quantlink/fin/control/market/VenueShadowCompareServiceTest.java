package com.quantlink.fin.control.market;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VenueShadowCompareServiceTest {
    @Test
    void reportsVenueLedgerDifferences() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString())).thenReturn(List.of(
            Map.of("account_id", "A", "instrument_id", "au2612",
                "venue_long", 2, "ledger_long", 1, "venue_short", 0, "ledger_short", 0)));
        VenueShadowCompareService service = new VenueShadowCompareService(jdbc, true);
        Map<String, Object> result = service.compare();
        assertFalse((Boolean) result.get("passed"));
        assertEquals(1, ((List<?>) result.get("differences")).size());
    }

    @Test
    void disabledCompareIsExplicitlyBypassed() {
        VenueShadowCompareService service =
            new VenueShadowCompareService(mock(JdbcTemplate.class), false);
        assertTrue((Boolean) service.compare().get("passed"));
    }
}
