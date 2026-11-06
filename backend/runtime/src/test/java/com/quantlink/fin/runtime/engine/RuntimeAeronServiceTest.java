package com.quantlink.fin.runtime.engine;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.RuntimeOrderClient;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.runtime.strategy.Strategy;
import com.quantlink.fin.runtime.strategy.StrategyContext;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.OrderRequestDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeAeronServiceTest {
    @Test
    void marketDataInAndOrderOutOverAeron() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            RuntimeOrderClient orderClient = new RuntimeOrderClient(aeron);
            Strategy strategy = new Strategy() {
                @Override
                public String id() {
                    return "test";
                }

                @Override
                public void onMarketData(StrategyContext context, MarketDataMessage message) {
                    context.sendOrder(new OrderIntent("test", message.instrumentId(), Side.BUY,
                        message.askPrices()[0], 1, false, TimeInForce.DAY));
                }
            };
            RuntimeEngine engine = new RuntimeEngine(new Portfolio(1_000_000), java.util.List.of(),
                java.util.List.of(strategy), orderClient);
            RuntimeAeronService service = new RuntimeAeronService(aeron, engine, orderClient);
            MarketDataPublisher publisher = new MarketDataPublisher(aeron);
            Subscription orderSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);

            try (service; orderClient; publisher; orderSub) {
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(service.isConnected() && orderSub.isConnected()) && System.nanoTime() < deadline) {
                    service.poll(10, ignored -> {
                    });
                }
                assertTrue(service.isConnected());

                publisher.publish(new MarketDataMessage(
                    "au2612", 1L, 918.42, 0, 0,
                    new double[]{918.40, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
                    new double[]{918.44, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false
                ));

                AtomicReference<OrderRequestDecoder> decoded = new AtomicReference<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (decoded.get() == null && System.nanoTime() < deadline) {
                    service.poll(10, ignored -> {
                    });
                    orderSub.poll((b, offset, length, header) -> {
                        OrderRequestDecoder decoder = new OrderRequestDecoder()
                            .wrapAndApplyHeader(b, offset, new MessageHeaderDecoder());
                        decoded.set(decoder);
                    }, 10);
                }

                assertTrue(decoded.get() != null, "no order request received");
                assertEquals("au2612", decoded.get().instrumentId());
                assertEquals(1, decoded.get().qty());
                assertEquals(918.44, decoded.get().price(), 1e-9);
            }
        }
    }
}
