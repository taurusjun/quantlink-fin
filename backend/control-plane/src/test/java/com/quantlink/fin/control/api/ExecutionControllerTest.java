package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ExecutionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionControllerTest {
    private static ExecutionController.OrsRequest request(String adapter, String venue) {
        return new ExecutionController.OrsRequest(
            "ors-1", "agent-1", venue, "TEST-001", adapter, "", "STOPPED", 1001L,
            "aeron:ipc", 2100,
            "aeron:ipc", 2101,
            "aeron:ipc", 2102,
            "aeron:ipc", 2103,
            "aeron:ipc", 1100,
            "aeron:ipc", 2006);
    }

    @Test
    void rejectsAccountVenueMismatch() {
        ExecutionMapper mapper = mock(ExecutionMapper.class);
        when(mapper.findAccountVenue("TEST-001")).thenReturn("SIMGUOSHENG");
        ExecutionController controller = new ExecutionController(mapper);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> controller.upsertOrs(request("CTP", "SIMNOW")));
        assertEquals(422, ex.getStatusCode().value());
        verify(mapper, never()).upsertOrs(anyString(), anyString(), anyString(), anyString(),
            anyString(), anyString(), anyString(), anyInt(), anyString(), anyInt(), anyString(),
            anyInt(), anyString(), anyInt(), anyString(), anyInt(), anyString(), anyInt(),
            anyString(), anyInt());
    }

    @Test
    void rejectsUnknownAccount() {
        ExecutionMapper mapper = mock(ExecutionMapper.class);
        when(mapper.findAccountVenue("TEST-001")).thenReturn(null);
        ExecutionController controller = new ExecutionController(mapper);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> controller.upsertOrs(request("CTP", "SIMNOW")));
        assertEquals(400, ex.getStatusCode().value());
    }

    @Test
    void rejectsAdapterKindWhenMissing() {
        ExecutionMapper mapper = mock(ExecutionMapper.class);
        when(mapper.findAccountVenue("TEST-001")).thenReturn("SIMNOW");
        ExecutionController controller = new ExecutionController(mapper);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> controller.upsertOrs(request(null, "SIMNOW")));
        assertEquals(400, ex.getStatusCode().value());
    }

    @Test
    void rejectsStreamWriterConflict() {
        ExecutionMapper mapper = mock(ExecutionMapper.class);
        when(mapper.findAccountVenue("TEST-001")).thenReturn("SIMNOW");
        when(mapper.countActiveStreamConflicts(anyString(), anyString(), anyInt(), anyString(),
            anyInt(), anyString(), anyInt(), anyString(), anyInt(), anyString(), anyInt()))
            .thenReturn(1);
        ExecutionController controller = new ExecutionController(mapper);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> controller.upsertOrs(request("CTP", "SIMNOW")));
        assertEquals(422, ex.getStatusCode().value());
    }

    @Test
    void acceptsCurrentRouteAndPositionStream() {
        ExecutionMapper mapper = mock(ExecutionMapper.class);
        when(mapper.findAccountVenue("TEST-001")).thenReturn("SIMNOW");
        when(mapper.countActiveStreamConflicts(anyString(), anyString(), anyInt(), anyString(),
            anyInt(), anyString(), anyInt(), anyString(), anyInt(), anyString(), anyInt()))
            .thenReturn(0);
        ExecutionController controller = new ExecutionController(mapper);

        controller.upsertOrs(request("CTP", "SIMNOW"));

        verify(mapper).upsertOrs(eq("ors-1"), eq("agent-1"), eq("SIMNOW"), eq("TEST-001"),
            eq("CTP"), eq(""), eq("STOPPED"), eq(1001L),
            eq("aeron:ipc"), eq(2100), eq("aeron:ipc"), eq(2101),
            eq("aeron:ipc"), eq(2102), eq("aeron:ipc"), eq(2103),
            eq("aeron:ipc"), eq(1100), eq("aeron:ipc"), eq(2006));
    }
}
