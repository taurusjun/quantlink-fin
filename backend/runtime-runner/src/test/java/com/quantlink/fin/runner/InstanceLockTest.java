package com.quantlink.fin.runner;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstanceLockTest {
    @Test
    void secondRunnerForTheSameInstanceIsRejected() throws Exception {
        Path dir = Files.createTempDirectory("qf-instance-lock");
        Path path = InstanceLock.lockPath(dir.toString(), "deploy-TEST-1");
        try (InstanceLock first = InstanceLock.acquire(path)) {
            assertTrue(Files.exists(first.path()));
            assertThrows(IllegalStateException.class, () -> InstanceLock.acquire(path));
        }
        // The lock is released with the process, so a restart can take it again.
        try (InstanceLock again = InstanceLock.acquire(path)) {
            assertTrue(Files.exists(again.path()));
        }
    }
}
