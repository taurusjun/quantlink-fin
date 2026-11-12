package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class DailyBarIndicatorEngineTest {
    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");

    private static IndicatorSpec spec() {
        return new IndicatorSpec("ik1_daily", "SIMNOW", "SHFE", "au2612", "1d", 1);
    }

    private static MarketEvent event(long seq, LocalDate day, int hour, double close) {
        long millis = LocalDateTime.of(day, java.time.LocalTime.of(hour, 0))
            .atZone(SH).toInstant().toEpochMilli();
        return new MarketEvent("SIMNOW", "SHFE", "au2612", 1, seq,
            seq * 100, 100, millis, close);
    }

    @Test
    void dailyBarIsFirstClassIndicatorAndRestores() {
        InMemoryArchive archive = new InMemoryArchive(1, 1001);
        FakeLeaseAuthority leases = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = leases.acquire("engine-1");
        ValueStore values = new ValueStore(leases);
        IndicatorEngine engine = new IndicatorEngine(archive, leases, values);
        engine.start(lease);
        engine.loadCatalog(List.of(spec()));

        engine.onEvent(event(1, LocalDate.of(2026, 11, 11), 9, 100));
        engine.onEvent(event(2, LocalDate.of(2026, 11, 11), 15, 104));
        engine.onEvent(event(3, LocalDate.of(2026, 11, 12), 9, 106));

        IndicatorState state = engine.state("ik1_daily");
        assertEquals("DAILY_BAR", state.stateType());
        assertEquals(106, state.value(), 1e-9);
        assertEquals(3, state.samples());
        assertNotNull(values.get("ik1_daily"));

        EngineSnapshot.Snapshot snapshot = engine.snapshot();
        assertEquals("DAILY_BAR",
            snapshot.indicators().get("ik1_daily").stateType());

        IndicatorEngine restarted = new IndicatorEngine(archive, leases, values);
        restarted.loadCatalog(List.of(spec()));
        restarted.restart(snapshot, lease);
        assertEquals(106, restarted.state("ik1_daily").value(), 1e-9);
        assertEquals(3, restarted.state("ik1_daily").samples());
    }
}
