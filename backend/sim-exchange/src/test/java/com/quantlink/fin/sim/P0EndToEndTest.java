package com.quantlink.fin.sim;

import com.quantlink.fin.replay.ReplayTick;
import com.quantlink.fin.replay.U50CsvReplayReader;
import com.quantlink.fin.synthetic.SyntheticChainConfig;
import com.quantlink.fin.synthetic.SyntheticChainGenerator;
import com.quantlink.fin.synthetic.SyntheticOption;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class P0EndToEndTest {
    @Test
    void replayFutureSyntheticChainAndSimFill() throws Exception {
        Path fixture = Path.of("../../tests/fixtures/u50_sample.csv");
        List<ReplayTick> ticks = new ArrayList<>();
        new U50CsvReplayReader(fixture, Set.of("ad2605"), 1).replay(ticks::add);
        assertEquals(1, ticks.size(), "expected one ad2605 future tick");

        ReplayTick future = ticks.get(0);
        assertEquals("ad2605", future.instrumentId());
        assertTrue(future.lastPrice() > 0);

        SyntheticChainConfig config = new SyntheticChainConfig(
            "ad2605", List.of(YearMonth.of(2026, 5)), 100.0, 5, 5, 1.0, 1,
            0.20, -0.10, 0.01, 0.02, 2
        );
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(
            config, future.lastPrice(), LocalDate.of(2026, 3, 17));
        assertEquals(10, chain.size());

        SimExchange exchange = new SimExchange(1_000_000, 0.0);
        for (SyntheticOption option : chain) {
            exchange.updateMarketData(new SimMarketData(
                option.instrumentId(),
                new double[]{option.bid()},
                new int[]{10},
                new double[]{option.ask()},
                new int[]{10}
            ));
        }

        SyntheticOption first = chain.get(0);
        SimOrderUpdate update = exchange.submit(new SimOrderRequest(
            1L, first.instrumentId(), SimSide.BUY, first.ask(), 2, false, SimTimeInForce.DAY), 1L);
        assertEquals(SimOrderStatus.FILLED, update.status());
        assertEquals(2, exchange.position(first.instrumentId()).netQty());
        assertTrue(exchange.account().cash() < 1_000_000);
    }
}
