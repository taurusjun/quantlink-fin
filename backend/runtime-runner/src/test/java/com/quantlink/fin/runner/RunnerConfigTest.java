package com.quantlink.fin.runner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunnerConfigTest {
    @TempDir
    Path temp;

    @Test
    void parsesStrategyAndConnectionSettings() throws Exception {
        Path config = temp.resolve("strategy.properties");
        Files.writeString(config, """
            strategyId=TEST-STRAT-OPT-01
            strategyType=option_quoting
            version=v0.1.0
            accountId=SIMLOCAL-001
            orsId=ors-simlocal-001
            controlPlaneUrl=http://127.0.0.1:18081/
            controlPlaneUser=test_admin
            controlPlanePassword=test
            pollMillis=250
            orderThrottleMillis=4000
            optionId=au2612C920
            underlyingId=au2612
            strike=920
            """);
        RunnerConfig loaded = RunnerConfig.load(config);
        assertEquals("TEST-STRAT-OPT-01", loaded.strategyId());
        assertEquals("option_quoting", loaded.strategyType());
        assertEquals("http://127.0.0.1:18081", loaded.controlPlaneUrl());
        assertEquals(250, loaded.pollMillis());
        assertEquals(4000, loaded.orderThrottleMillis());
        assertEquals(920, loaded.getDouble("strike", 0));
        assertTrue(StrategyFactory.create(loaded) != null);
    }

    @Test
    void createsHedgingStrategy() throws Exception {
        Path config = temp.resolve("hedge.properties");
        Files.writeString(config, """
            strategyId=TEST-STRAT-HEDGE-01
            strategyType=simple_hedging
            accountId=SIMLOCAL-001
            orsId=ors-simlocal-001
            controlPlaneUrl=http://127.0.0.1:18081
            hedgeInstrumentId=au2612
            delta.au2612=1.0
            """);
        RunnerConfig loaded = RunnerConfig.load(config);
        assertEquals("TEST-STRAT-HEDGE-01", StrategyFactory.create(loaded).id());
    }
}
