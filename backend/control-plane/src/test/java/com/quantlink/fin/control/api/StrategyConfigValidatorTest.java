package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StrategyConfigValidatorTest {
    @Test
    void optionQuotingRequiresOptionId() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("option_quoting", "{\"underlying\":\"au2612\"}"));
        assertTrue(error.getMessage().contains("optionId"));
    }

    @Test
    void optionQuotingRequiresUnderlyingContext() {
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("option_quoting", "{\"optionId\":\"au2612C920\"}"));
    }

    @Test
    void validOptionConfigPasses() {
        assertDoesNotThrow(() -> StrategyConfigValidator.validate("option_quoting",
            "{\"underlying\":\"au2612\",\"underlyingId\":\"au2612\",\"optionId\":\"au2612C920\"}"));
        // underlyingId alone is enough; the runner defaults it to the underlying.
        assertDoesNotThrow(() -> StrategyConfigValidator.validate("option_quoting",
            "{\"underlyingId\":\"au2612\",\"optionId\":\"au2612C920\"}"));
    }

    @Test
    void futuresPairRequiresTwoDistinctLegs() {
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("futures_pair", "{\"leg1\":\"au2612\"}"));
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("futures_pair",
                "{\"leg1\":\"au2612\",\"leg2\":\"au2612\"}"));
        assertDoesNotThrow(() -> StrategyConfigValidator.validate("futures_pair",
            "{\"leg1\":\"au2612\",\"leg2\":\"au2701\"}"));
    }

    @Test
    void simpleHedgingRequiresHedgeInstrument() {
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("simple_hedging", "{}"));
        assertDoesNotThrow(() -> StrategyConfigValidator.validate("simple_hedging",
            "{\"hedgeInstrumentId\":\"au2612\"}"));
    }

    @Test
    void unknownTypeAndInvalidJson() {
        assertDoesNotThrow(() -> StrategyConfigValidator.validate("custom", "{}"));
        assertDoesNotThrow(() -> StrategyConfigValidator.validate(null, "not-json"));
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("option_quoting", "not-json"));
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigValidator.validate("option_quoting", "[1,2]"));
    }
}
