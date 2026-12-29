package com.quantlink.fin.runner.volrev;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The strategy's parameters, from the {@code volReversion} block of the strategy
 * version's {@code config_json}. Defaults are research m17's
 * ({@code scripts/run_d_bt_all.py}, {@code backtest/phase1.Phase1Config},
 * {@code backtest/signals_carry.CarryConfig}); docs/architecture/32 lists them.
 */
public record VolRevConfig(
    List<Chain> chains,
    double minExcess,
    double rearmFrac,
    double spreadMult,
    double exitFrac,
    long checkEveryMs,
    long sampleMs,
    int warmupTicks,
    double minK,
    double maxK,
    double minIv,
    double maxIv,
    double maxSpreadRel,
    double poolPct,
    int lotQty,
    int maxLotsPerContract,
    int maxLotsTotal,
    int noOpenDays,
    double hsNeighborhood,
    double hedgeThreshold,
    boolean requireWarmCenter,
    double maxLoss,
    long phaseStartDelayMs,
    long centreStaleOpenMs,
    long centreStaleExitMs
) {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** ACTIVE opens and closes; HOLD_ONLY only closes and hedges (the month after a roll). */
    public enum Mode { ACTIVE, HOLD_ONLY }

    /** One option chain, keyed by its same-month futures contract. */
    public record Chain(String underlying, Mode mode, int maxLots) {
        public Chain {
            if (underlying == null || underlying.isBlank()) {
                throw new IllegalArgumentException("chain underlying is required");
            }
            if (mode == null) mode = Mode.ACTIVE;
            if (maxLots < 0) throw new IllegalArgumentException("chain maxLots must not be negative");
        }
    }

    public VolRevConfig {
        chains = List.copyOf(chains);
        if (chains.isEmpty()) throw new IllegalArgumentException("volReversion.chains is empty");
        if (lotQty <= 0) throw new IllegalArgumentException("lotQty must be positive");
        if (maxLotsPerContract < 0 || maxLotsTotal < 0) throw new IllegalArgumentException("negative lot limit");
        if (!(hedgeThreshold > 0)) throw new IllegalArgumentException("hedgeThreshold must be positive");
        if (sampleMs <= 0 || checkEveryMs <= 0) throw new IllegalArgumentException("sampleMs/checkEverySec must be positive");
        if (phaseStartDelayMs < 0) throw new IllegalArgumentException("phaseStartDelaySec must not be negative");
        if (centreStaleOpenMs <= 0 || centreStaleExitMs < centreStaleOpenMs) {
            throw new IllegalArgumentException("need 0 < centreStaleOpenSec <= centreStaleExitSec");
        }
    }

    /** Parses the whole {@code config_json} text. */
    public static VolRevConfig parse(String configJson) {
        try {
            Object root = JSON.readValue(configJson == null || configJson.isBlank() ? "{}" : configJson, Map.class);
            if (!(root instanceof Map<?, ?> map) || !(map.get("volReversion") instanceof Map<?, ?> block)) {
                throw new IllegalArgumentException("config_json has no volReversion block");
            }
            Map<String, Object> values = new LinkedHashMap<>();
            block.forEach((key, value) -> values.put(String.valueOf(key), value));
            return fromMap(values);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("config_json is not valid JSON: " + ex.getMessage(), ex);
        }
    }

    static VolRevConfig fromMap(Map<String, Object> values) {
        int total = lotLimit(values.getOrDefault("maxLotsTotal", 20));
        List<Chain> chains = new ArrayList<>();
        if (values.get("chains") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> chain) {
                    Object mode = chain.get("mode");
                    chains.add(new Chain(String.valueOf(chain.get("underlying")).trim(),
                        mode == null ? Mode.ACTIVE : Mode.valueOf(String.valueOf(mode).trim().toUpperCase(Locale.ROOT)),
                        chain.containsKey("maxLots") ? lotLimit(chain.get("maxLots")) : total));
                }
            }
        }
        return new VolRevConfig(chains,
            num(values, "minExcess", 0.005),
            num(values, "rearmFrac", 0.8),
            num(values, "spreadMult", 1.5),
            num(values, "exitFrac", 0.0),
            (long) (num(values, "checkEverySec", 30) * 1000),
            (long) num(values, "sampleMs", 1000),
            (int) num(values, "warmupTicks", 30),
            num(values, "minK", 0.8),
            num(values, "maxK", 1.2),
            num(values, "minIv", 0.01),
            num(values, "maxIv", 3.0),
            num(values, "maxSpreadRel", 0.25),
            num(values, "poolPct", 0.10),
            (int) num(values, "lotQty", 1),
            lotLimit(values.getOrDefault("maxLotsPerContract", 1)),
            total,
            (int) num(values, "noOpenDays", 2),
            num(values, "hsNeighborhood", 0.10),
            num(values, "hedgeThreshold", 0.8),
            !Boolean.FALSE.equals(values.get("requireWarmCenter")),
            num(values, "maxLoss", 0),
            (long) (num(values, "phaseStartDelaySec", 60) * 1000),
            (long) (num(values, "centreStaleOpenSec", 180) * 1000),
            (long) (num(values, "centreStaleExitSec", 600) * 1000));
    }

    private static int lotLimit(Object value) {
        try {
            return new java.math.BigDecimal(String.valueOf(value).trim()).intValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new IllegalArgumentException("lot limit must be an integer: " + value, ex);
        }
    }

    /** Limits are live parameters, not part of the chain identity. */
    String chainsKey() {
        StringBuilder key = new StringBuilder();
        for (Chain chain : chains) key.append(chain.underlying()).append('=').append(chain.mode()).append(';');
        return key.toString();
    }

    private static double num(Map<String, Object> values, String key, double fallback) {
        Object value = values.get(key);
        if (value == null) return fallback;
        if (value instanceof Number number) return number.doubleValue();
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) return fallback;
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("volReversion." + key + " is not a number: " + text, ex);
        }
    }
}
