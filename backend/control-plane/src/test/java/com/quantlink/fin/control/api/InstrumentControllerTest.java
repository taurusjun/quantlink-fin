package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.InstrumentMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InstrumentControllerTest {
    private final InstrumentMapper mapper = mock(InstrumentMapper.class);
    private final InstrumentController controller = new InstrumentController(mapper);

    private static InstrumentController.InstrumentRequest option(Double tickSize) {
        return new InstrumentController.InstrumentRequest("ag2702C11000", "SHFE", "ag", "OPTION",
            "ag2702", 2702, 11000.0, "C", 15, tickSize, 1, true);
    }

    @Test
    void anInstrumentIsNotCreatedWithoutItsTick() {
        // a default tick would be a guess every consumer takes as real
        for (Double tick : new Double[] {null, 0.0, -0.5}) {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.create(option(tick)));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }
        verify(mapper, never()).insert(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theTickGivenIsTheTickStored() {
        controller.create(option(0.5));
        ArgumentCaptor<Map<String, Object>> row = ArgumentCaptor.forClass(Map.class);
        verify(mapper).insert(row.capture());
        assertEquals(0.5, row.getValue().get("tickSize"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anUpdateKeepsTheTickWhenNoneIsGivenAndRejectsANonPositiveOne() {
        when(mapper.update(any())).thenReturn(1);
        controller.update("ag2702C11000", option(null));
        ArgumentCaptor<Map<String, Object>> row = ArgumentCaptor.forClass(Map.class);
        verify(mapper).update(row.capture());
        assertNull(row.getValue().get("tickSize"), "COALESCE keeps the stored tick");

        assertThrows(ResponseStatusException.class, () -> controller.update("ag2702C11000", option(0.0)));
    }
}
