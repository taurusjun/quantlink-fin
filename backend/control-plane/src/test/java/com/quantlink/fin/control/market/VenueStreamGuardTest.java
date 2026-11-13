package com.quantlink.fin.control.market;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VenueStreamGuardTest {
    private static Map<String, Object> row(String ors, int order) {
        return Map.of("ors_id", ors, "order_stream", order);
    }

    @Test
    void rejectsTwoWritersOnTheSameStream() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(List.of(row("A", 2100), row("B", 2100)));
        VenueStreamGuard guard = new VenueStreamGuard(jdbc);

        assertThrows(IllegalStateException.class, guard::validate);
    }

    @Test
    void acceptsUniqueStreams() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(List.of(row("A", 2100), row("B", 2110)));
        VenueStreamGuard guard = new VenueStreamGuard(jdbc);

        assertDoesNotThrow(guard::validate);
    }
}
