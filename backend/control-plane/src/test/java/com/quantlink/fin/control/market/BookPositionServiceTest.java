package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.BookPositionMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookPositionServiceTest {
    @Test
    void seedsEmptyManualBookFromVenueTruth() {
        BookPositionMapper mapper = mock(BookPositionMapper.class);
        when(mapper.find(anyString(), anyString(), anyString(), anyString())).thenReturn(null);
        BookPositionService service = new BookPositionService(mapper);
        service.seedFromVenue("00000000-0000-0000-0000-000000000001", "MANUAL",
            "TEST-GUOSHENG", "SIMGUOSHENG", "SHFE", "au2612",
            Map.of("long_qty", 0, "short_qty", 3, "today_long", 0, "today_short", 0,
                "yesterday_long", 0, "yesterday_short", 3, "avg_price", 1148.0,
                "long_avg_price", 0, "short_avg_price", 1148.0));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> row = ArgumentCaptor.forClass(Map.class);
        verify(mapper).upsert(row.capture());
        assertEquals(3, row.getValue().get("shortQty"));
        assertEquals(3, row.getValue().get("yesterdayShort"));
        assertEquals("MANUAL", row.getValue().get("bookType"));
    }

    @Test
    void doesNotOverwriteNonEmptyBook() {
        BookPositionMapper mapper = mock(BookPositionMapper.class);
        when(mapper.find(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(Map.of("long_qty", 0, "short_qty", 2));
        BookPositionService service = new BookPositionService(mapper);
        service.seedFromVenue("00000000-0000-0000-0000-000000000001", "MANUAL",
            "TEST-GUOSHENG", "SIMGUOSHENG", "SHFE", "au2612",
            Map.of("long_qty", 0, "short_qty", 3));
        verify(mapper, never()).upsert(any());
    }
}
