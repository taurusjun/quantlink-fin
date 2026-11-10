package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.strategy.FuturesPairStrategy;
import com.quantlink.fin.runtime.strategy.OptionQuotingStrategy;
import com.quantlink.fin.runtime.strategy.SimpleHedgingStrategy;
import com.quantlink.fin.runtime.strategy.Strategy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public final class StrategyFactory {
    private StrategyFactory() {
    }

    public static Strategy create(RunnerConfig config) {
        return switch (config.strategyType()) {
            case "option_quoting" -> optionQuoting(config);
            case "simple_hedging" -> simpleHedging(config);
            case "futures_pair" -> futuresPair(config);
            default -> throw new IllegalArgumentException(
                "unsupported strategyType: " + config.strategyType());
        };
    }

    private static Strategy optionQuoting(RunnerConfig config) {
        String optionId = config.get("optionId", "");
        if (optionId.isBlank()) {
            // Refuse to start instead of emitting an order with no instrument on
            // every loop iteration.
            throw new IllegalArgumentException("option_quoting requires optionId: strategy="
                + config.strategyId());
        }
        return new OptionQuotingStrategy(new OptionQuotingStrategy.Config(
            config.strategyId(),
            optionId,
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

    private static Strategy futuresPair(RunnerConfig config) {
        String leg1 = config.get("leg1", "");
        String leg2 = config.get("leg2", "");
        if (leg1.isBlank() || leg2.isBlank() || leg1.equals(leg2)) {
            throw new IllegalArgumentException(
                "futures_pair requires two distinct legs: leg1=" + leg1 + " leg2=" + leg2);
        }
        double dailyInitAvg = config.getDouble("dailyInitAvg", 0);
        String dailyInitFile = config.get("dailyInitFile", "");
        if (dailyInitAvg == 0 && !dailyInitFile.isBlank()) {
            dailyInitAvg = readDailyInitAvg(Path.of(dailyInitFile));
        }
        validateFeeFile(config);
        return new FuturesPairStrategy(new FuturesPairStrategy.Config(
            config.strategyId(),
            config.get("leg1", ""),
            config.get("leg2", ""),
            config.getDouble("priceRatio", 1),
            config.getDouble("tickSize", 1),
            dailyInitAvg,
            config.getDouble("alpha", 0.0000240672),
            config.getDouble("avgSpreadAway", 60),
            config.getDouble("entrySpread", 0.2),
            config.getDouble("exitSpread", 0.1),
            config.getInt("orderQty", 1),
            config.getInt("maxPairPosition", 1),
            config.getLong("cooldownMillis", 3000),
            config.getDouble("slopTicks", 0.5),
            config.getLong("hedgeTimeoutMillis", 5000)
        ));
    }

    private static double readDailyInitAvg(Path path) {
        try {
            List<String> lines = Files.readAllLines(path);
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("daily_init file is empty: " + path);
            }
            String[] header = lines.get(0).trim().split("\\s+");
            int avgIndex = -1;
            for (int i = 0; i < header.length; i++) {
                if ("avgPx".equals(header[i])) {
                    avgIndex = i;
                    break;
                }
            }
            if (avgIndex < 0 || lines.size() < 2) {
                throw new IllegalArgumentException("daily_init missing avgPx: " + path);
            }
            String[] values = lines.get(1).trim().split("\\s+");
            return Double.parseDouble(values[avgIndex]);
        } catch (IOException ex) {
            throw new IllegalArgumentException("cannot read daily_init: " + path, ex);
        }
    }

    private static void validateFeeFile(RunnerConfig config) {
        String feeFile = config.get("feeFile", "");
        if (feeFile.isBlank()) {
            return;
        }
        Path path = Path.of(feeFile);
        try {
            List<String> lines = Files.readAllLines(path);
            String leg1 = config.get("leg1", "");
            String leg2 = config.get("leg2", "");
            boolean has1 = lines.stream().anyMatch(line -> line.contains("," + leg1 + ","));
            boolean has2 = lines.stream().anyMatch(line -> line.contains("," + leg2 + ","));
            if (!has1 || !has2) {
                throw new IllegalArgumentException("fee.csv missing leg: " + leg1 + " / " + leg2);
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("cannot read fee.csv: " + path, ex);
        }
    }

    private static Strategy simpleHedging(RunnerConfig config) {
        String hedgeInstrument = config.get("hedgeInstrumentId", "au2612");
        if (hedgeInstrument.isBlank()) {
            throw new IllegalArgumentException(
                "simple_hedging requires hedgeInstrumentId: strategy=" + config.strategyId());
        }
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
