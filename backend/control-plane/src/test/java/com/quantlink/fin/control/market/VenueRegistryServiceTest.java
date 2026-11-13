package com.quantlink.fin.control.market;

import com.quantlink.fin.aeron.VenuePorts;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VenueRegistryServiceTest {
    @Test
    void derivesCapabilitiesFromOrsStreams() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Map<String, Object> row = new java.util.HashMap<>();
        row.put("id", "SIMNOW");
        row.put("venue_type", "CTP");
        row.put("enabled", true);
        row.put("md_stream", 1100);
        row.put("order_stream", 2100);
        row.put("cancel_stream", 2101);
        row.put("update_stream", 2102);
        row.put("trade_stream", 2103);
        row.put("position_stream", 2006);
        row.put("account_stream", 2007);
        row.put("order_snapshot_stream", 2008);
        row.put("trade_snapshot_stream", 2009);
        when(jdbc.queryForList(anyString())).thenReturn(List.of(row));
        VenueRegistryService registry = new VenueRegistryService(jdbc);
        VenuePorts.VenueDescriptor descriptor = registry.require("SIMNOW");
        assertTrue(descriptor.capabilities().contains(VenuePorts.Capability.MD));
        assertTrue(descriptor.capabilities().contains(VenuePorts.Capability.TRADE_SNAPSHOT));
        assertThrows(IllegalArgumentException.class, () -> registry.require("UNKNOWN"));
    }
}
