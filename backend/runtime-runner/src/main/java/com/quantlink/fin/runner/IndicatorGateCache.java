package com.quantlink.fin.runner;

import java.util.Map;

/**
 * Last indicator-gate verdict the control plane published for one strategy.
 *
 * <p>The risk thread refreshes it over HTTP; the order path only reads it, so
 * no HTTP runs while an order is being submitted. Opens are fail-closed: an
 * unknown or stale verdict rejects the open exactly as a refused gate does.</p>
 */
final class IndicatorGateCache {
    private record Verdict(boolean allowed, String reason, long fetchedAtMillis) {
    }

    private volatile Verdict verdict;

    /** Stores the gate response ({@code allowed}, {@code reason}) fetched at {@code nowMillis}. */
    void update(Map<String, Object> gate, long nowMillis) {
        Object reason = gate == null ? null : gate.get("reason");
        verdict = new Verdict(gate != null && Boolean.TRUE.equals(gate.get("allowed")),
            reason == null ? "" : String.valueOf(reason), nowMillis);
    }

    /** Throws unless a verdict younger than {@code maxAgeMillis} allows opening. */
    void requireOpenAllowed(long nowMillis, long maxAgeMillis) {
        Verdict current = verdict;
        if (current == null) {
            throw new IllegalStateException("indicator gate not loaded yet; OPEN is fail-closed");
        }
        long age = nowMillis - current.fetchedAtMillis();
        if (age > maxAgeMillis) {
            throw new IllegalStateException("indicator gate is stale; ageMs=" + age
                + " maxAgeMs=" + maxAgeMillis + "; OPEN is fail-closed");
        }
        if (!current.allowed()) {
            throw new IllegalStateException("indicator gate rejected open: " + current.reason());
        }
    }
}
