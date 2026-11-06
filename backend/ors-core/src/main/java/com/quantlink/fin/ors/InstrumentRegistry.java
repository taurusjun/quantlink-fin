package com.quantlink.fin.ors;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Instrument registry. Options are first-class: every option knows its
 * underlying, expiry, strike and call/put side, and can be queried as a chain.
 */
public final class InstrumentRegistry {
    public enum Type {
        FUTURE,
        OPTION
    }

    public record Instrument(
        String id,
        String exchange,
        String product,
        Type type,
        String underlyingId,
        int expiry,
        double strike,
        String callPut,
        int multiplier,
        double tickSize,
        int lotSize
    ) {
        public Instrument {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("instrument id is required");
            }
            if (exchange == null || exchange.isBlank()) {
                throw new IllegalArgumentException("exchange is required");
            }
            if (type == Type.OPTION) {
                if (underlyingId == null || underlyingId.isBlank()) {
                    throw new IllegalArgumentException("option must have underlying: " + id);
                }
                if (strike <= 0 || expiry <= 0) {
                    throw new IllegalArgumentException("option must have strike/expiry: " + id);
                }
                if (!"C".equals(callPut) && !"P".equals(callPut)) {
                    throw new IllegalArgumentException("callPut must be C or P: " + id);
                }
            }
        }
    }

    private final Map<String, Instrument> byId = new HashMap<>();
    private final Map<String, List<Instrument>> optionsByUnderlying = new HashMap<>();
    private final Map<String, List<Instrument>> byExchange = new HashMap<>();

    public void add(Instrument instrument) {
        if (byId.putIfAbsent(instrument.id(), instrument) != null) {
            throw new IllegalArgumentException("duplicate instrument: " + instrument.id());
        }
        byExchange.computeIfAbsent(instrument.exchange(), ignored -> new ArrayList<>()).add(instrument);
        if (instrument.type() == Type.OPTION) {
            optionsByUnderlying.computeIfAbsent(instrument.underlyingId(), ignored -> new ArrayList<>())
                .add(instrument);
        }
    }

    public void addAll(List<Instrument> instruments) {
        instruments.forEach(this::add);
    }

    public Optional<Instrument> find(String instrumentId) {
        return Optional.ofNullable(byId.get(instrumentId));
    }

    public Instrument require(String instrumentId) {
        return find(instrumentId).orElseThrow(() ->
            new IllegalArgumentException("unknown instrument: " + instrumentId));
    }

    public List<Instrument> optionChain(String underlyingId) {
        List<Instrument> chain = new ArrayList<>(optionsByUnderlying.getOrDefault(underlyingId, List.of()));
        chain.sort(Comparator
            .comparingInt(Instrument::expiry)
            .thenComparingDouble(Instrument::strike)
            .thenComparing(Instrument::callPut));
        return chain;
    }

    public List<Instrument> exchangeInstruments(String exchange) {
        return List.copyOf(byExchange.getOrDefault(exchange, List.of()));
    }

    public List<Instrument> all() {
        return List.copyOf(byId.values());
    }

    public int size() {
        return byId.size();
    }
}
