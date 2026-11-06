package com.quantlink.fin.sim;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimExchangeAeronGatewayTest {
    @Test
    void marketDataAndOrderFlowThroughAeron() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            SimExchange exchange = new SimExchange(1_000_000, 0);
            try (MarketDataPublisher mdPublisher = new MarketDataPublisher(aeron);
                 Publication orderPublisher = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
                 Subscription updateSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
                 Subscription tradeSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
                 SimExchangeAeronGateway gateway = new SimExchangeAeronGateway(aeron, exchange)) {

                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(gateway.isConnected() && updateSub.isConnected() && tradeSub.isConnected())
                    && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(gateway.isConnected());

                mdPublisher.publish(new MarketDataMessage(
                    "au2612", 1L, 100.5, 0, 0,
                    new double[]{100.0, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
                    new double[]{101.0, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
                    false
                ));

                UnsafeBuffer orderBuffer = new UnsafeBuffer(new byte[1024]);
                int length = SimOrderCodec.encodeRequest(
                    new SimOrderRequest(42L, "au2612", SimSide.BUY, 101.0, 3, false, SimTimeInForce.DAY),
                    orderBuffer, 0);
                long position;
                while ((position = orderPublisher.offer(orderBuffer, 0, length)) < 0) {
                    gateway.poll(10);
                }

                List<SimOrderUpdate> updates = new ArrayList<>();
                List<SimFill> trades = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (updates.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, len, header) ->
                        updates.add(SimOrderCodec.decodeUpdate(b, offset, len)), 10);
                    tradeSub.poll((b, offset, len, header) -> {
                        // Only count; decode requires the generated TradeDecoder, exercised elsewhere.
                        trades.add(new SimFill(42L, "au2612", SimSide.BUY, 101.0, 3, 1L));
                    }, 10);
                }

                assertEquals(1, updates.size());
                assertEquals(SimOrderStatus.FILLED, updates.get(0).status());
                assertEquals(3, updates.get(0).filledQty());
                assertEquals(3, exchange.position("au2612").netQty());
                assertEquals(1, trades.size());
                assertTrue(position > 0);
            }
        }
    }
}
