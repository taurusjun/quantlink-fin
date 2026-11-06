package com.quantlink.fin.replay;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

public final class ReplayStats {
    private long total;
    private long futures;
    private long options;
    private long malformed;
    private long filtered;
    private final Map<String, Long> bySymbol = new TreeMap<>();

    public void accept(ReplayTick tick) {
        total++;
        if (tick.option()) {
            options++;
        } else {
            futures++;
        }
        bySymbol.merge(tick.instrumentId(), 1L, Long::sum);
    }

    public void markMalformed() {
        malformed++;
    }

    public void markFiltered() {
        filtered++;
    }

    public long total() {
        return total;
    }

    public long futures() {
        return futures;
    }

    public long options() {
        return options;
    }

    public long malformed() {
        return malformed;
    }

    public long filtered() {
        return filtered;
    }

    public Map<String, Long> bySymbol() {
        return Collections.unmodifiableMap(bySymbol);
    }

    @Override
    public String toString() {
        return "ReplayStats{total=%d, futures=%d, options=%d, malformed=%d, filtered=%d, symbols=%d}"
            .formatted(total, futures, options, malformed, filtered, bySymbol.size());
    }
}
