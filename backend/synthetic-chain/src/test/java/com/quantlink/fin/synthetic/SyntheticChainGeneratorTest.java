package com.quantlink.fin.synthetic;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyntheticChainGeneratorTest {
    private static final SyntheticChainConfig CONFIG = new SyntheticChainConfig(
        "au2612",
        List.of(YearMonth.of(2026, 12)),
        20.0,
        10,
        1000,
        0.02,
        1,
        0.18,
        -0.15,
        0.02,
        0.02,
        2
    );
    private static final LocalDate DATE = LocalDate.of(2026, 11, 6);
    private static final double FORWARD = 918.42;

    @Test
    void generatesTenStrikesAsTwentyOptions() {
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(CONFIG, FORWARD, DATE);
        assertEquals(20, chain.size());
        assertEquals(10, chain.stream().filter(SyntheticOption::isCall).count());
        assertEquals(10, chain.stream().filter(o -> !o.isCall()).count());
        assertTrue(chain.stream().allMatch(SyntheticOption::synthetic));
        assertTrue(chain.stream().allMatch(o -> o.instrumentId().startsWith("au2612")));
    }

    @Test
    void deterministicForSameInputs() {
        List<SyntheticOption> a = SyntheticChainGenerator.generate(CONFIG, FORWARD, DATE);
        List<SyntheticOption> b = SyntheticChainGenerator.generate(CONFIG, FORWARD, DATE);
        assertEquals(a, b);
    }

    @Test
    void negativeSkewRaisesLowStrikeIv() {
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(CONFIG, FORWARD, DATE);
        double lowStrikeIv = chain.get(0).iv();
        double highStrikeIv = chain.get(chain.size() - 2).iv();
        assertTrue(lowStrikeIv > highStrikeIv,
            "low strike IV should be higher: " + lowStrikeIv + " vs " + highStrikeIv);
    }

    @Test
    void callPutParityHolds() {
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(CONFIG, FORWARD, DATE);
        for (int i = 0; i < chain.size(); i += 2) {
            SyntheticOption call = chain.get(i);
            SyntheticOption put = chain.get(i + 1);
            double years = SyntheticChainGenerator.yearsToExpiry(DATE, call.expiry());
            double expected = Math.exp(-CONFIG.rate() * years) * (FORWARD - call.strike());
            assertEquals(expected, call.theo() - put.theo(), 1e-8,
                "parity at strike " + call.strike());
        }
    }

    @Test
    void quotesAndGreeksAreSane() {
        for (SyntheticOption o : SyntheticChainGenerator.generate(CONFIG, FORWARD, DATE)) {
            assertTrue(o.bid() > 0);
            assertTrue(o.bid() < o.ask());
            assertTrue(o.theo() >= 0);
            assertTrue(o.vega() > 0);
            if (o.isCall()) {
                assertTrue(o.delta() >= 0 && o.delta() <= 1.0);
            } else {
                assertTrue(o.delta() <= 0 && o.delta() >= -1.0);
            }
        }
    }

    @Test
    void expiryInPastIsClampedToOneDay() {
        double years = SyntheticChainGenerator.yearsToExpiry(LocalDate.of(2027, 1, 1), YearMonth.of(2026, 12));
        assertEquals(1.0 / 365.0, years, 1e-12);
        assertFalse(Double.isNaN(years));
    }
}
