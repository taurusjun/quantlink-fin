package com.quantlink.fin.control.aeron;

/** Keeps a failing stream from turning one error into a journal-wide log flood. */
final class ThrottledLog {
    private final long intervalMs;
    private long nextAt;

    ThrottledLog(long intervalMs) {
        this.intervalMs = intervalMs;
    }

    synchronized boolean allow() {
        long now = System.currentTimeMillis();
        if (now < nextAt) return false;
        nextAt = now + intervalMs;
        return true;
    }
}
