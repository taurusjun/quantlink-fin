package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegmentedApplyCutJournalTest {
    @Test
    void preparedAppliedAndAbortedRecoverByOffset(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            journal.appendPrepared("a1", "c1", "i1", "{}");
            journal.appendApplied("a1", "c1", "i1", "{}");
            journal.appendPrepared("a2", "c1", "i1", "{}");
            journal.appendAborted("a2", "c1", "i1", "{}");
        }
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            SegmentedApplyCutJournal.Recovery recovery = journal.scan();
            assertEquals(4, recovery.entries().size());
            assertEquals(SegmentedApplyCutJournal.RecordType.APPLIED,
                recovery.latest("a1").orElseThrow().type());
            assertEquals(SegmentedApplyCutJournal.RecordType.ABORTED,
                recovery.latest("a2").orElseThrow().type());
            assertTrue(recovery.safeCheckpointOffset() > 0);
        }
    }

    @Test
    void tornTailIsTruncatedAndValidRecordsSurvive(@TempDir Path dir) throws Exception {
        Path segment = dir.resolve("applycut-000001.aqj");
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            journal.appendPrepared("a1", "c1", "i1", "{}");
            journal.appendApplied("a1", "c1", "i1", "{}");
        }
        Files.write(segment, new byte[]{'A', 'Q', 'J', '1', 0, 1}, java.nio.file.StandardOpenOption.APPEND);
        long beforeOpen = Files.size(segment);
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            assertTrue(Files.size(segment) < beforeOpen);
            assertEquals(2, journal.scan().entries().size());
        }
    }

    @Test
    void middleCorruptionFailsClosed(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            journal.appendPrepared("a1", "c1", "i1", "{}");
            journal.appendApplied("a1", "c1", "i1", "{}");
        }
        Path segment = dir.resolve("applycut-000001.aqj");
        byte[] bytes = Files.readAllBytes(segment);
        bytes[20] ^= 0x7f;
        Files.write(segment, bytes);
        assertThrows(java.io.IOException.class,
            () -> new SegmentedApplyCutJournal(dir, 4096));
    }

    @Test
    void oversizedPayloadIsRejected(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            assertThrows(IllegalArgumentException.class,
                () -> journal.appendPrepared("a1", "c1", "i1", "x".repeat(70_000)));
        }
    }

    @Test
    void checkpointDoesNotPassPrepared(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            var prepared = journal.appendPrepared("a1", "c1", "i1", "{}");
            assertEquals(0, journal.scan().safeCheckpointOffset());
            var applied = journal.appendApplied("a1", "c1", "i1", "{}");
            assertEquals(applied.endOffset(), journal.scan().safeCheckpointOffset());
            journal.appendPrepared("a2", "c1", "i1", "{}");
            assertEquals(applied.endOffset(), journal.scan().safeCheckpointOffset());
        }
    }

    @Test
    void abortedCutIsNeverTreatedAsApplied(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            journal.appendPrepared("a1", "c1", "i1", "{}");
            journal.appendAborted("a1", "c1", "i1", "{}");
        }
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            SegmentedApplyCutJournal.Recovery recovery = journal.scan();
            assertEquals(SegmentedApplyCutJournal.RecordType.ABORTED,
                recovery.latest("a1").orElseThrow().type());
            assertEquals(recovery.latest("a1").orElseThrow().endOffset(),
                recovery.safeCheckpointOffset());
        }
    }

    @Test
    void latestUsesLargestOffsetForTheSameApplyId(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            journal.appendPrepared("same", "c1", "i1", "{}");
            journal.appendApplied("same", "c1", "i1", "{}");
            journal.appendPrepared("same", "c2", "i1", "{}");
        }
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 4096)) {
            SegmentedApplyCutJournal.Entry latest = journal.scan().latest("same").orElseThrow();
            assertEquals(SegmentedApplyCutJournal.RecordType.PREPARED, latest.type());
            assertEquals("c2", latest.cutId());
            assertEquals(0, journal.scan().safeCheckpointOffset() - journal.scan().entries()
                .stream().filter(e -> e.type() != SegmentedApplyCutJournal.RecordType.PREPARED)
                .mapToLong(SegmentedApplyCutJournal.Entry::endOffset).max().orElse(0));
        }
    }

    @Test
    void segmentRollKeepsLatestBySegmentAndOffset(@TempDir Path dir) throws Exception {
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 300)) {
            journal.appendPrepared("a1", "c1", "i1", "{}");
            journal.appendApplied("a1", "c1", "i1", "{}");
            journal.appendPrepared("a2", "c2", "i1", "{}");
            journal.appendApplied("a2", "c2", "i1", "{}");
        }
        try (SegmentedApplyCutJournal journal = new SegmentedApplyCutJournal(dir, 300)) {
            assertEquals(2, journal.scan().latest("a2").orElseThrow().segmentId());
        }
    }
}
