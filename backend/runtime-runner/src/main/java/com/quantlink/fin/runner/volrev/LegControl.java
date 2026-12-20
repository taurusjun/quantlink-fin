package com.quantlink.fin.runner.volrev;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A trader's control of one option sub-strategy (docs/architecture/33 §3): what
 * it may do and how big. Immutable; a new revision replaces the whole set.
 *
 * @param maxLots   lots the contract may hold, null for the version's {@code maxLotsPerContract}
 * @param lotQty    lots per entry, null for the version's {@code lotQty}
 * @param thetaMult multiplier of the entry band: above 1 the contract needs a larger deviation to open
 */
record LegControl(Mode mode, Integer maxLots, Integer lotQty, double thetaMult) {
    enum Mode {
        /** opens and closes */
        ACTIVE,
        /** closes only */
        CLOSE_ONLY,
        /** sends nothing; its lots still count in the portfolio delta the futures hedge */
        HALT,
        /** closes every lot at the opposite price on the next acceptable book, then behaves as HALT */
        FLATTEN
    }

    static final LegControl DEFAULT = new LegControl(Mode.ACTIVE, null, null, 1.0);

    LegControl {
        if (mode == null) throw new IllegalArgumentException("mode is required");
        if (maxLots != null && maxLots < 0) throw new IllegalArgumentException("maxLots < 0");
        if (lotQty != null && lotQty < 1) throw new IllegalArgumentException("lotQty < 1");
        if (!(Double.isFinite(thetaMult) && thetaMult > 0)) throw new IllegalArgumentException("thetaMult <= 0");
    }

    boolean opens() {
        return mode == Mode.ACTIVE;
    }

    /** Ordinary exits (the 30 s reversion check) run. */
    boolean exits() {
        return mode == Mode.ACTIVE || mode == Mode.CLOSE_ONLY;
    }

    /**
     * One revision of a strategy's controls: every contract not listed is {@link #DEFAULT}.
     *
     * @param byInstrument option code -> its control
     */
    record Controls(long revision, Map<String, LegControl> byInstrument) {
        static final Controls NONE = new Controls(0, Map.of());

        Controls {
            byInstrument = Map.copyOf(byInstrument);
        }

        LegControl of(String instrumentId) {
            return byInstrument.getOrDefault(instrumentId, DEFAULT);
        }

        /**
         * The control plane's {@code GET /strategies/{id}/leg-controls} body, or a replay file entry.
         * A row that does not parse is a programming error on one side: it throws.
         */
        static Controls parse(JsonNode body) {
            Map<String, LegControl> out = new LinkedHashMap<>();
            for (JsonNode row : body.path("controls")) {
                String id = row.path("instrumentId").asText("");
                if (id.isBlank()) throw new IllegalArgumentException("control without instrumentId");
                out.put(id, new LegControl(Mode.valueOf(row.path("mode").asText()),
                    row.hasNonNull("maxLots") ? row.get("maxLots").asInt() : null,
                    row.hasNonNull("lotQty") ? row.get("lotQty").asInt() : null,
                    row.hasNonNull("thetaMult") ? row.get("thetaMult").asDouble() : 1.0));
            }
            return new Controls(body.path("revision").asLong(0), out);
        }
    }
}
