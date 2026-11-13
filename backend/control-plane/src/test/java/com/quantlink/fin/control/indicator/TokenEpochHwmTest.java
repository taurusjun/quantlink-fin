package com.quantlink.fin.control.indicator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TokenEpochHwmTest {
    @Test
    void missingFileStartsAtZeroAndAdvancesAtomically(@TempDir Path dir) throws Exception {
        TokenEpochHwm hwm = new TokenEpochHwm(dir.resolve("epoch.hwm"));
        assertEquals(0, hwm.read());
        assertEquals(7, hwm.ensureAtLeast(7));
        assertEquals(7, hwm.read());
        assertEquals(7, hwm.ensureAtLeast(3), "must never move backwards");
    }

    @Test
    void corruptFileFailsClosed(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("epoch.hwm");
        Files.writeString(file, "not-a-number");
        TokenEpochHwm hwm = new TokenEpochHwm(file);
        assertThrows(IOException.class, hwm::read);
    }

    @Test
    void pitrLowerDatabaseDoesNotLowerTheFile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("epoch.hwm");
        Files.writeString(file, "42");
        TokenEpochHwm hwm = new TokenEpochHwm(file);
        assertEquals(42, hwm.ensureAtLeast(10));
        assertEquals(42, hwm.read());
    }
}
