package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Session resolution for contracts the instrument master does not list yet.
 *
 * <p>The option panel subscribes whatever the quote cache holds, which can run
 * ahead of the instrument table. A contract without an entry must still get its
 * product's night session, otherwise every night is reported as closed.</p>
 */
class InstrumentSessionServiceTest {
    private final InstrumentSessionMapper mapper = mock(InstrumentSessionMapper.class);
    private final InstrumentSessionService service = new InstrumentSessionService(mapper);

    private static List<String> types(List<InstrumentSessionService.Phase> phases) {
        return phases.stream().map(InstrumentSessionService.Phase::type).toList();
    }

    private InstrumentSessionService.Phase night(List<InstrumentSessionService.Phase> phases) {
        return phases.stream().filter(phase -> "NIGHT".equals(phase.type())).findFirst().orElse(null);
    }

    @Test
    void aListedContractUsesItsOwnExchange() {
        when(mapper.findSessions("au2612")).thenReturn(List.of());
        when(mapper.findExchange("au2612")).thenReturn("SHFE");
        List<InstrumentSessionService.Phase> phases = service.phases("au2612");
        assertTrue(types(phases).contains("NIGHT"));
        assertEquals(LocalTime.of(2, 30), night(phases).end());
    }

    @Test
    void aContractMissingFromTheInstrumentMasterFallsBackToItsProduct() {
        // the panel's chain: discovered from the quote cache, not in the table
        when(mapper.findSessions("ag2701")).thenReturn(List.of());
        when(mapper.findExchange("ag2701")).thenReturn(null);
        when(mapper.findExchangeByProduct("ag")).thenReturn("SHFE");
        List<InstrumentSessionService.Phase> phases = service.phases("ag2701");
        assertTrue(types(phases).contains("NIGHT"), "a silver contract must have a night session");
        assertEquals(LocalTime.of(21, 0), night(phases).start());
        assertEquals(LocalTime.of(2, 30), night(phases).end());
    }

    @Test
    void aProductWithoutAnyListedContractHasDaySessionsOnly() {
        when(mapper.findSessions("zz2701")).thenReturn(List.of());
        when(mapper.findExchange("zz2701")).thenReturn(null);
        when(mapper.findExchangeByProduct("zz")).thenReturn(null);
        List<InstrumentSessionService.Phase> phases = service.phases("zz2701");
        assertTrue(types(phases).contains("DAY_AM"));
        assertNull(night(phases), "an unknown product must not be given a night session");
    }

    @Test
    void explicitSessionRowsWinOverTheDefaults() {
        when(mapper.findSessions("ag2701")).thenReturn(List.of(
            Map.of("session_type", "DAY", "start_time", "09:00", "end_time", "15:00")));
        when(mapper.findExchange("ag2701")).thenReturn("SHFE");
        List<Map<String, Object>> rows = service.sessions("ag2701");
        assertEquals(1, rows.size());
        assertEquals("DAY", rows.get(0).get("session_type"));
    }

    @Test
    void aluminiumHasNoNightSession() {
        // SHFE aluminium genuinely trades by day only; the fallback must not add one
        when(mapper.findSessions("al2701")).thenReturn(List.of());
        when(mapper.findExchange("al2701")).thenReturn(null);
        when(mapper.findExchangeByProduct("al")).thenReturn(null);
        List<InstrumentSessionService.Phase> phases = service.phases("al2701");
        assertNull(night(phases));
        assertTrue(types(phases).contains("DAY_PM"));
    }

    @Test
    void theProductCodeIsTheLettersBeforeTheMonth() {
        assertEquals("ag", InstrumentSessionService.productOf("ag2701"));
        assertEquals("au", InstrumentSessionService.productOf("au2701C500"));
        assertEquals("rb", InstrumentSessionService.productOf("rb2701"));
        assertEquals("lc", InstrumentSessionService.productOf("lc2702-C-91000"));
        assertNull(InstrumentSessionService.productOf("2701"));
        assertNull(InstrumentSessionService.productOf(null));
    }

    @Test
    void tradableNowFollowsThePhases() {
        when(mapper.findSessions(anyString())).thenReturn(List.of());
        when(mapper.findExchange(anyString())).thenReturn("SHFE");
        assertTrue(service.tradableNow("au2612", LocalTime.of(10, 0)));
        assertTrue(service.tradableNow("au2612", LocalTime.of(22, 0)));
        // the 10:15-10:30 break and the lunch break are not tradable
        assertEquals(false, service.tradableNow("au2612", LocalTime.of(10, 20)));
        assertEquals(false, service.tradableNow("au2612", LocalTime.of(12, 0)));
    }
}
