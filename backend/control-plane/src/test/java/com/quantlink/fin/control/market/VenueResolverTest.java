package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.TradingMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VenueResolverTest {
    @Test
    void resolvesFromAccountWhenRequestOmitsVenue() {
        TradingMapper mapper = mock(TradingMapper.class);
        when(mapper.findAccountVenue("ACC")).thenReturn("SIMNOW");
        when(mapper.findVenue("SIMNOW"))
            .thenReturn(List.of(Map.of("venue_type", "CTP", "enabled", true)));
        VenueResolver resolver = new VenueResolver(mapper);

        VenueResolver.ResolvedVenue venue = resolver.resolve(null, "ACC");
        assertEquals("SIMNOW", venue.id());
        assertFalse(venue.simulated());
        assertTrue(venue.enabled());
    }

    @Test
    void mapsLegacyAliasesThroughVenueType() {
        TradingMapper mapper = mock(TradingMapper.class);
        when(mapper.findVenueByType("CTP")).thenReturn("SIMNOW");
        when(mapper.findVenueByType("SIM")).thenReturn("SIMVENUE");
        when(mapper.findVenue("SIMNOW"))
            .thenReturn(List.of(Map.of("venue_type", "CTP", "enabled", true)));
        when(mapper.findVenue("SIMVENUE"))
            .thenReturn(List.of(Map.of("venue_type", "SIM", "enabled", true)));
        VenueResolver resolver = new VenueResolver(mapper);

        assertEquals("SIMNOW", resolver.resolve("CTP", "ACC").id());
        VenueResolver.ResolvedVenue sim = resolver.resolve("SIM", "ACC");
        assertEquals("SIMVENUE", sim.id());
        assertTrue(sim.simulated());
        assertTrue(resolver.isSimulated("SIMVENUE", "ACC"));
    }

    @Test
    void unknownVenueFailsClosed() {
        TradingMapper mapper = mock(TradingMapper.class);
        when(mapper.findVenue("NOPE")).thenReturn(List.of());
        VenueResolver resolver = new VenueResolver(mapper);

        assertNull(resolver.resolve("NOPE", "ACC"));
        assertFalse(resolver.isSimulated("NOPE", "ACC"));
    }
}
