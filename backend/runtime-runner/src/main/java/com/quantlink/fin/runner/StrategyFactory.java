package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.strategy.OptionQuotingStrategy;
import com.quantlink.fin.runtime.strategy.SimpleHedgingStrategy;
import com.quantlink.fin.runtime.strategy.Strategy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

public final class StrategyFactory {
    private StrategyFactory() {
    }

    public static Strategy create(RunnerConfig config) {
        return switch (config.strategyType()) {
            case "option_quoting" -> optionQuoting(config);
            case "simple_hedging" -> simpleHedging(config);
            default -> throw new IllegalArgumentException(
                "unsupported strategyType: " + config.strategyType());
        };
    }

    private static Strategy optionQuoting(RunnerConfig config) {
        return new OptionQuotingStrategy(new OptionQuotingStrategy.Config(
            config.strategyId(),
            config.get("optionId", ""),
            config.get("underlyingId", "au2612"),
            config.getDouble("strike", 0),
            config.getDouble("years", 0.05),
            config.getDouble("rate", 0.02),
            config.getDouble("iv", 0.18),
            config.getBoolean("call", true),
            config.getDouble("tickSize", 0.02),
            config.getInt("quoteWidthTicks", 2),
            config.getInt("maxPosition", 5),
            config.getDouble("positionSkewTicks", 0.5)
        ));
    }

    private static Strategy simpleHedging(RunnerConfig config) {
        String hedgeInstrument = config.get("hedgeInstrumentId", "au2612");
        Map<String, Double> deltas = new LinkedHashMap<>();
        Properties properties = config.properties();
        for (String key : properties.stringPropertyNames()) {
            if (!key.startsWith("delta.")) {
                continue;
            }
            String instrument = key.substring("delta.".length());
            deltas.put(instrument, Double.parseDouble(properties.getProperty(key).trim()));
        }
        if (deltas.isEmpty()) {
            deltas.put(hedgeInstrument, 1.0);
        }
        return new SimpleHedgingStrategy(new SimpleHedgingStrategy.Config(
            config.strategyId(),
            hedgeInstrument,
            config.getDouble("deltaThreshold", 0.5),
            config.getInt("maxOrderQty", 1)
        ), deltas);
    }
}
