package com.quantlink.fin.sim;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataPublisher;
import com.quantlink.fin.replay.ReplayTick;
import com.quantlink.fin.replay.U50CsvReplayReader;
import com.quantlink.fin.synthetic.SyntheticChainConfig;
import com.quantlink.fin.synthetic.SyntheticChainGenerator;
import com.quantlink.fin.synthetic.SyntheticChainPublisher;
import com.quantlink.fin.synthetic.SyntheticOption;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class P0AeronEndToEndTest {
    @Test
    void replayFutureSyntheticChainAeronAndSimFill() throws Exception {
        Path fixture = Path.of("../../tests/fixtures/u50_sample.csv");
        List<ReplayTick> ticks = new ArrayList<>();
        new U50CsvReplayReader(fixture, Set.of("ad2605"), 1).replay(ticks::add);
        assertEquals(1, ticks.size());
        ReplayTick future = ticks.get(0);

        SyntheticChainConfig config = new SyntheticChainConfig(
            "ad2605", List.of(YearMonth.of(2026, 5)), 100.0, 5, 5, 1.0, 1,
            0.20, -0.10, 0.01, 0.02, 2
        );
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(
            config, future.lastPrice(), LocalDate.of(2026, 3, 17));

        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            SimExchange exchange = new SimExchange(1_000_000, 0);
            try (SyntheticChainPublisher chainPublisher = new SyntheticChainPublisher(aeron);
                 MarketDataPublisher mdPublisher = new MarketDataPublisher(aeron);
                 Publication orderPublisher = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
                 Subscription updateSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
                 Subscription tradeSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
                 SimExchangeAeronGateway gateway = new SimExchangeAeronGateway(aeron, exchange)) {

                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(gateway.isConnected() && updateSub.isConnected() && tradeSub.isConnected()) && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(gateway.isConnected());

                // Replay the future tick and synthetic option chain through the same Aeron MD stream.
                mdPublisher.publish(new com.quantlink.fin.aeron.MarketDataMessage(
                    future.instrumentId(), future.timestampNanos(), future.lastPrice(), future.volume(),
                    future.openInterest(), future.bidPrices(), future.bidQtys(),
                    future.askPrices(), future.askQtys(), false));
                chainPublisher.publish(chain, future.timestampNanos());

                // Let the gateway consume all MD before submitting the order.
                for (int i = 0; i < 100; i++) {
                    gateway.poll(100);
                }

                SyntheticOption option = chain.get(0);
                UnsafeBuffer orderBuffer = new UnsafeBuffer(new byte[1024]);
                int length = SimOrderCodec.encodeRequest(new SimOrderRequest(
                    100L, option.instrumentId(), SimSide.BUY, option.ask(), 2, false, SimTimeInForce.DAY),
                    orderBuffer, 0);
                while (orderPublisher.offer(orderBuffer, 0, length) < 0) {
                    gateway.poll(10);
                }

                List<SimOrderUpdate> updates = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (updates.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, len, header) ->
                        updates.add(SimOrderCodec.decodeUpdate(b, offset, len)), 10);
                }

                assertEquals(1, updates.size());
                assertEquals(SimOrderStatus.FILLED, updates.get(0).status());
                assertEquals(2, exchange.position(option.instrumentId()).netQty());
                assertTrue(exchange.account().cash() < 1_000_000);
            }
        }
    }
}
