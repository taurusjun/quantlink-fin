package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrsAeronGatewayTest {
    @Test
    void marketDataAndOrderFlowThroughOrsCore() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            InstrumentRegistry registry = new InstrumentRegistry();
            registry.add(new InstrumentRegistry.Instrument(
                "au2612", "SHFE", "au", InstrumentRegistry.Type.FUTURE,
                null, 0, 0, null, 10, 0.02, 1));
            AccountLedger ledger = new AccountLedger(1_000_000, 0.10);
            OrsCore core = new OrsCore(registry, ledger, 0.0001);
            core.registerExchange("SHFE", new SimExchangeAdapter("SHFE-SIM", new SimExchange(1_000_000, 0)));

            try (MarketDataPublisher mdPublisher = new MarketDataPublisher(aeron);
                 Publication orderPublisher = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
                 Subscription updateSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
                 Subscription tradeSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
                 OrsAeronGateway gateway = new OrsAeronGateway(aeron, core)) {

                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(gateway.isConnected() && updateSub.isConnected() && tradeSub.isConnected())
                    && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(gateway.isConnected());

                mdPublisher.publish(new MarketDataMessage(
                    "au2612", 1L, 100, 0, 0,
                    new double[]{99.98, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
                    new double[]{100.02, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false));

                UnsafeBuffer orderBuffer = new UnsafeBuffer(new byte[1024]);
                int length = SimOrderCodec.encodeRequest(new SimOrderRequest(
                    7L, "au2612", SimSide.BUY, 100.02, 2, false, SimTimeInForce.DAY), orderBuffer, 0);
                while (orderPublisher.offer(orderBuffer, 0, length) < 0) {
                    gateway.poll(10);
                }

                List<Integer> updates = new ArrayList<>();
                List<Integer> tradeCount = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (updates.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, len, header) ->
                        updates.add(SimOrderCodec.decodeUpdate(b, offset, len).filledQty()), 10);
                    tradeSub.poll((b, offset, len, header) -> tradeCount.add(1), 10);
                }

                assertEquals(List.of(2), updates);
                assertEquals(1, tradeCount.size());
                assertEquals(2, ledger.position("TEST-001", "au2612").netQty());
                assertEquals(1, core.processedOrders());
            }
        }
    }
}
