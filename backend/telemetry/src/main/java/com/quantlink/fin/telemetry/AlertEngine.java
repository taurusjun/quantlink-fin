package com.quantlink.fin.telemetry;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Simple threshold alert state machine. A rule fires after N consecutive
 * breaches and recovers after M consecutive healthy samples.
 */
public final class AlertEngine {
    public enum State {
        OK,
        FIRING
    }

    public record Rule(
        String name,
        double threshold,
        int breachCount,
        int recoverCount,
        boolean above
    ) {
        public Rule {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("alert name is required");
            }
            if (breachCount <= 0 || recoverCount <= 0) {
                throw new IllegalArgumentException("breach/recover counts must be positive");
            }
        }

        boolean breached(double value) {
            return above ? value > threshold : value < threshold;
        }
    }

    public record Alert(
        String name,
        State state,
        boolean changed,
        double value,
        String message,
        Instant at
    ) {
    }

    private static final class Runtime {
        int breaches;
        int recoveries;
        State state = State.OK;
    }

    private final Map<String, Rule> rules = new HashMap<>();
    private final Map<String, Runtime> runtime = new HashMap<>();

    public AlertEngine add(Rule rule) {
        rules.put(rule.name(), rule);
        runtime.put(rule.name(), new Runtime());
        return this;
    }

    public Alert onMetric(String name, double value, Instant at) {
        Rule rule = rules.get(name);
        Runtime state = runtime.get(name);
        if (rule == null || state == null) {
            return null;
        }
        if (rule.breached(value)) {
            state.breaches++;
            state.recoveries = 0;
            if (state.state == State.OK && state.breaches >= rule.breachCount()) {
                state.state = State.FIRING;
                return new Alert(name, State.FIRING, true, value,
                    "threshold breached: " + value + " vs " + rule.threshold(), at);
            }
        } else {
            state.recoveries++;
            state.breaches = 0;
            if (state.state == State.FIRING && state.recoveries >= rule.recoverCount()) {
                state.state = State.OK;
                return new Alert(name, State.OK, true, value,
                    "recovered: " + value, at);
            }
        }
        return new Alert(name, state.state, false, value, "", at);
    }

    public State state(String name) {
        Runtime state = runtime.get(name);
        return state == null ? State.OK : state.state;
    }
}
