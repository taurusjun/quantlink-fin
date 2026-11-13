package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndicatorEngineSliceTest {
    private static final String CP = "SIMNOW";
    private static final String EX = "SHFE";
    private static final String INSTRUMENT = "au2612";
    private static final int SESSION = 7;

    private static MarketEvent event(long seq, long position, long time, double close) {
        return new MarketEvent(CP, EX, INSTRUMENT, SESSION, seq, position, 100, time, close);
    }

    private static IndicatorSpec spec() {
        return new IndicatorSpec("ik1_test_ema", CP, EX, INSTRUMENT, "1m", 3);
    }

    private static InMemoryArchive archiveWith(int count) {
        InMemoryArchive archive = new InMemoryArchive(1L, 1001);
        for (int i = 1; i <= count; i++) {
            archive.append(event(i, 1_000L + (i - 1) * 100L,
                1_700_000_000_000L + (i - 1) * 60_000L, 100.0 + i));
        }
        return archive;
    }

    @Test
    void hotAddReplaysOnlyUpToApplyCut() {
        InMemoryArchive archive = archiveWith(5);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = authority.acquire("engine-1");
        ValueStore values = new ValueStore(authority);
        IndicatorEngine engine = new IndicatorEngine(archive, authority, values);
        engine.start(lease);
        engine.loadCatalog(List.of(spec()));

        engine.onEvent(event(1, 1_000, 1_700_000_000_000L, 101));
        engine.onEvent(event(2, 1_100, 1_700_000_060_000L, 102));

        ApplyCut cut = engine.addIndicator(spec());

        assertEquals(1_200L, cut.cut().nextPosition());
        assertEquals(2, engine.state(spec().indicatorId()).samples());
        assertNotNull(values.get(spec().indicatorId()));

        engine.onEvent(event(3, 1_200, 1_700_000_120_000L, 103));
        assertEquals(3, engine.state(spec().indicatorId()).samples());
    }

    @Test
    void restartReplaysExclusiveGapAfterSnapshot() {
        InMemoryArchive archive = archiveWith(5);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = authority.acquire("engine-1");
        ValueStore values = new ValueStore(authority);
        IndicatorEngine first = new IndicatorEngine(archive, authority, values);
        first.start(lease);
        first.loadCatalog(List.of(spec()));
        first.onEvent(event(1, 1_000, 1_700_000_000_000L, 101));
        first.onEvent(event(2, 1_100, 1_700_000_060_000L, 102));
        first.onEvent(event(3, 1_200, 1_700_000_120_000L, 103));
        EngineSnapshot.Snapshot snapshot = first.snapshot();

        IndicatorEngine restarted = new IndicatorEngine(archive, authority, values);
        restarted.loadCatalog(List.of(spec()));
        restarted.restart(snapshot, lease);

        assertEquals(5, restarted.state(spec().indicatorId()).samples());

        IndicatorEngine continuous = new IndicatorEngine(archive, authority, values);
        continuous.start(lease);
        continuous.loadCatalog(List.of(spec()));
        for (int i = 1; i <= 5; i++) {
            continuous.onEvent(event(i, 1_000L + (i - 1) * 100L,
                1_700_000_000_000L + (i - 1) * 60_000L, 100.0 + i));
        }
        assertEquals(continuous.state(spec().indicatorId()).value(),
            restarted.state(spec().indicatorId()).value(), 1e-12);
    }

    @Test
    void oldLeaseCannotRenewOrPublishAfterEpochBump() {
        InMemoryArchive archive = archiveWith(2);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease oldLease = authority.acquire("engine-old");
        ValueStore values = new ValueStore(authority);
        IndicatorEngine oldEngine = new IndicatorEngine(archive, authority, values);
        oldEngine.start(oldLease);
        oldEngine.loadCatalog(List.of(spec()));
        oldEngine.onEvent(event(1, 1_000, 1_700_000_000_000L, 101));

        authority.bumpEpochAndFence();
        Lease newLease = authority.acquire("engine-new");
        assertNotNull(newLease);
        assertFalse(authority.renew(oldLease));
        assertFalse(values.publish(oldLease, spec().indicatorId(), 999, 1, 1));
        assertTrue(values.publish(newLease, spec().indicatorId(), 100,
            1_700_000_060_000L, 2));
    }

    @Test
    void liveBarrierDrainsEventsAfterCutAndPersistsApplyCut(@TempDir Path tempDir) throws Exception {
        InMemoryArchive archive = archiveWith(3);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = authority.acquire("engine-1");
        ValueStore values = new ValueStore(authority);
        IndicatorEngine engine = new IndicatorEngine(archive, authority, values);
        engine.start(lease);
        engine.loadCatalog(List.of(spec()));
        engine.onEvent(event(1, 1_000, 1_700_000_000_000L, 101));
        engine.onEvent(event(2, 1_100, 1_700_000_060_000L, 102));

        LiveFeed live = new LiveFeed();
        live.beginBuffer();
        live.publish(event(3, 1_200, 1_700_000_120_000L, 103));

        try (FileApplyCutJournal journal = new FileApplyCutJournal(tempDir)) {
            ApplyCut cut = engine.addIndicator(spec(), live, journal);
            assertEquals(2, cut.cut().position() == 1_100 ? 2 : -1);
            assertEquals(3, engine.state(spec().indicatorId()).samples());
            assertTrue(journal.read(cut.applyId()).isPresent());

            live.publish(event(4, 1_300, 1_700_000_180_000L, 104));
            assertEquals(4, engine.state(spec().indicatorId()).samples());
        }
    }

    @Test
    void resumesAddFromJournalAfterReplayCrash(@TempDir Path tempDir) throws Exception {
        InMemoryArchive archive = archiveWith(3);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = authority.acquire("engine-1");
        ValueStore values = new ValueStore(authority);
        FileApplyCutJournal journal = new FileApplyCutJournal(tempDir);
        Archive crashing = new Archive() {
            @Override
            public void replay(long recordingId, long fromPosition, long toPositionExclusive,
                               java.util.function.Consumer<MarketEvent> consumer) {
                archive.replay(recordingId, fromPosition, toPositionExclusive, event -> {
                    throw new IllegalStateException("simulated producer crash");
                });
            }

            @Override
            public StreamCut lastCut() {
                return archive.lastCut();
            }
        };

        IndicatorEngine engine = new IndicatorEngine(crashing, authority, values);
        engine.start(lease);
        engine.loadCatalog(List.of(spec()));
        engine.onEvent(event(1, 1_000, 1_700_000_000_000L, 101));
        engine.onEvent(event(2, 1_100, 1_700_000_060_000L, 102));

        assertThrows(IllegalStateException.class,
            () -> engine.addIndicator(spec(), null, journal));
        ApplyCut persisted = journal.latest().orElseThrow();
        assertTrue(journal.read(persisted.applyId()).isPresent());

        IndicatorEngine recovered = new IndicatorEngine(archive, authority, values);
        recovered.start(lease);
        recovered.loadCatalog(List.of(spec()));
        recovered.resumeAdd(spec(), persisted, null);

        assertEquals(2, recovered.state(spec().indicatorId()).samples());
        recovered.onEvent(event(3, 1_200, 1_700_000_120_000L, 103));
        assertEquals(3, recovered.state(spec().indicatorId()).samples());
        journal.close();
    }

    @Test
    void oldSessionDoesNotSuppressNewSessionWithSameSeq() {
        InMemoryArchive archive = archiveWith(2);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = authority.acquire("engine-1");
        ValueStore values = new ValueStore(authority);
        IndicatorEngine engine = new IndicatorEngine(archive, authority, values);
        engine.start(lease);
        engine.loadCatalog(List.of(spec()));

        engine.onEvent(new MarketEvent(CP, EX, INSTRUMENT, 7, 1L, 1_000L,
            100, 1_700_000_000_000L, 101));
        engine.onEvent(new MarketEvent(CP, EX, INSTRUMENT, 8, 1L, 1_100L,
            100, 1_700_000_060_000L, 102));

        assertEquals(2, engine.state(spec().indicatorId()).samples());
    }

    @Test
    void duplicateSequenceIsIgnoredWithinSession() {
        InMemoryArchive archive = archiveWith(2);
        FakeLeaseAuthority authority = new FakeLeaseAuthority(1, 3_600_000);
        Lease lease = authority.acquire("engine-1");
        ValueStore values = new ValueStore(authority);
        IndicatorEngine engine = new IndicatorEngine(archive, authority, values);
        engine.start(lease);
        engine.loadCatalog(List.of(spec()));

        MarketEvent first = event(1, 1_000, 1_700_000_000_000L, 101);
        engine.onEvent(first);
        engine.onEvent(first);

        assertEquals(1, engine.state(spec().indicatorId()).samples());
    }
}
