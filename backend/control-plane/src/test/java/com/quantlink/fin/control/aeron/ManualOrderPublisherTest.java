package com.quantlink.fin.control.aeron;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataPublisher;
import com.quantlink.fin.ors.AccountLedger;
import com.quantlink.fin.ors.InstrumentRegistry;
import com.quantlink.fin.ors.OrsAeronGateway;
import com.quantlink.fin.ors.OrsCore;
import com.quantlink.fin.ors.SimExchangeAdapter;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderStatus;
import io.aeron.Aeron;
import io.aeron.Subscription;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManualOrderPublisherTest {
    @Test
    void manualOrderReachesOrsGatewayOverAeron() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            ManualOrderPublisher publisher = new ManualOrderPublisher(true, harness.aeronDirectoryName());
            publisher.start();
            bindRoute(publisher);

            InstrumentRegistry registry = new InstrumentRegistry();
            registry.add(new InstrumentRegistry.Instrument(
                "au2612", "SHFE", "au", InstrumentRegistry.Type.FUTURE,
                null, 0, 0, null, 10, 0.02, 1));
            AccountLedger ledger = new AccountLedger(1_000_000, 0.1);
            OrsCore core = new OrsCore(registry, ledger, 0.0001);
            core.registerExchange("SHFE", new SimExchangeAdapter("SHFE-SIM", new SimExchange(1_000_000, 0)));

            try (MarketDataPublisher mdPublisher = new MarketDataPublisher(aeron);
                 Subscription updateSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
                 Subscription tradeSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
                 OrsAeronGateway gateway = new OrsAeronGateway(aeron, core)) {

                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(publisher.connected() && gateway.isConnected()
                    && updateSub.isConnected() && tradeSub.isConnected())
                    && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(publisher.connected());
                assertTrue(gateway.isConnected());

                mdPublisher.publish(new MarketDataMessage(
                    "au2612", 1L, 100, 0, 0,
                    new double[]{99.98, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
                    new double[]{100.02, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false));
                for (int i = 0; i < 50; i++) {
                    gateway.poll(10);
                }

                ManualOrderPublisher.Result result = publisher.publish(
                    9001L, "TEST-001", "au2612", "B", "OPEN", 100.02, 1);
                assertTrue(result.published());

                List<SimOrderStatus> statuses = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (statuses.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, length, header) ->
                        statuses.add(SimOrderCodec.decodeUpdate(b, offset, length).status()), 10);
                }

                assertEquals(List.of(SimOrderStatus.FILLED), statuses);
                assertEquals(1, ledger.position("TEST-001", "au2612").netQty());
            } finally {
                publisher.stop();
            }
        }
    }
    private static void bindRoute(ManualOrderPublisher publisher) {
        AeronOrderMapper routes = org.mockito.Mockito.mock(AeronOrderMapper.class);
        org.mockito.Mockito.when(routes.findRunningRoute("TEST-001")).thenReturn(java.util.Map.of(
            "order_channel", AeronStreams.CHANNEL,
            "order_stream", AeronStreams.ORDER_REQUEST,
            "cancel_channel", AeronStreams.CHANNEL,
            "cancel_stream", AeronStreams.CANCEL_REQUEST,
            "agent_id", "agent-test",
            "route_id", "ors-test",
            "venue_id", "SIMLOCAL",
            "fencing_token", 0L));
        ReflectionTestUtils.setField(publisher, "routeMapper", routes);
    }

    @Test
    void cancelRequestReachesOrsGateway() {
        try (AeronHarness harness = new AeronHarness()) {
            Aeron aeron = harness.aeron();
            ManualOrderPublisher publisher = new ManualOrderPublisher(true, harness.aeronDirectoryName());
            publisher.start();
            bindRoute(publisher);

            InstrumentRegistry registry = new InstrumentRegistry();
            registry.add(new InstrumentRegistry.Instrument(
                "au2612", "SHFE", "au", InstrumentRegistry.Type.FUTURE,
                null, 0, 0, null, 10, 0.02, 1));
            AccountLedger ledger = new AccountLedger(1_000_000, 0.1);
            OrsCore core = new OrsCore(registry, ledger, 0.0001);
            core.registerExchange("SHFE", new SimExchangeAdapter("SHFE-SIM", new SimExchange(1_000_000, 0)));

            try (MarketDataPublisher mdPublisher = new MarketDataPublisher(aeron);
                 Subscription updateSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
                 Subscription tradeSub = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
                 OrsAeronGateway gateway = new OrsAeronGateway(aeron, core)) {
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!(publisher.connected() && publisher.cancelConnected() && gateway.isConnected()
                    && updateSub.isConnected() && tradeSub.isConnected())
                    && System.nanoTime() < deadline) {
                    gateway.poll(10);
                }
                assertTrue(publisher.cancelConnected());

                mdPublisher.publish(new MarketDataMessage(
                    "au2612", 1L, 100, 0, 0,
                    new double[]{99.98, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
                    new double[]{100.02, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false));
                for (int i = 0; i < 50; i++) {
                    gateway.poll(10);
                }

                publisher.publish(9002L, "TEST-001", "au2612", "B", "OPEN", 99.00, 1);
                List<SimOrderStatus> statuses = new ArrayList<>();
                deadline = System.nanoTime() + 5_000_000_000L;
                while (statuses.isEmpty() && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, length, header) ->
                        statuses.add(SimOrderCodec.decodeUpdate(b, offset, length).status()), 10);
                }
                assertEquals(List.of(SimOrderStatus.OPEN), statuses);

                publisher.publishCancel(9002L, "TEST-001", "au2612");
                deadline = System.nanoTime() + 5_000_000_000L;
                while (statuses.size() < 2 && System.nanoTime() < deadline) {
                    gateway.poll(10);
                    updateSub.poll((b, offset, length, header) ->
                        statuses.add(SimOrderCodec.decodeUpdate(b, offset, length).status()), 10);
                }
                assertEquals(List.of(SimOrderStatus.OPEN, SimOrderStatus.CANCELED), statuses);
            } finally {
                publisher.stop();
            }
        }
    }

}
