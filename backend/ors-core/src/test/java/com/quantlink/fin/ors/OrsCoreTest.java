package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderStatus;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrsCoreTest {
    @Test
    void routesFuturesAndOptionsToExchangeAdapters() {
        InstrumentRegistry registry = new InstrumentRegistry();
        registry.add(InstrumentRegistryTest.future("au2612", "SHFE", "au"));
        registry.add(InstrumentRegistryTest.future("IF2603", "CFFEX", "IF"));

        AccountLedger ledger = new AccountLedger(1_000_000, 0.10);
        OrsCore core = new OrsCore(registry, ledger, 0.0001);
        SimExchangeAdapter shfe = new SimExchangeAdapter("SHFE-SIM", new SimExchange(1_000_000, 0));
        RecordingAdapter cffex = new RecordingAdapter("CFFEX-SIM");
        core.registerExchange("SHFE", shfe);
        core.registerExchange("CFFEX", cffex);

        core.onMarketData(new MarketDataMessage(
            "au2612", 1L, 100.0, 0, 0,
            new double[]{99.98, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0},
            new double[]{100.02, 0, 0, 0, 0}, new int[]{10, 0, 0, 0, 0}, false));

        OrsCore.RouteResult shfeResult = core.submit(new SimOrderRequest(
            1L, "au2612", SimSide.BUY, 100.02, 1, false, SimTimeInForce.DAY), 2L);
        assertEquals("SHFE-SIM", shfeResult.adapter());
        assertEquals(SimOrderStatus.FILLED, shfeResult.result().update().status());

        OrsCore.RouteResult cffexResult = core.submit(new SimOrderRequest(
            2L, "IF2603", SimSide.BUY, 3900, 2, false, SimTimeInForce.DAY), 3L);
        assertEquals("CFFEX-SIM", cffexResult.adapter());
        assertEquals(2, cffex.lastQty);

        assertEquals(1, ledger.position("TEST-001", "au2612").netQty());
        assertEquals(2, ledger.position("TEST-001", "IF2603").netQty());
        assertEquals(2, core.processedOrders());
        assertEquals(1, core.processedMarketData());
    }

    private static final class RecordingAdapter implements ExchangeAdapter {
        private final String name;
        private int lastQty;

        private RecordingAdapter(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public void onMarketData(MarketDataMessage message) {
        }

        @Override
        public SimExchange.SimResult submit(SimOrderRequest request, long timestampNanos) {
            lastQty = request.qty();
            SimOrderUpdate update = new SimOrderUpdate(request.clientOrderId(), request.instrumentId(),
                request.side(), SimOrderStatus.FILLED, request.qty(), 0, request.price(), "");
            List<SimFill> fills = List.of(new SimFill(request.clientOrderId(), request.instrumentId(),
                request.side(), request.price(), request.qty(), timestampNanos));
            return new SimExchange.SimResult(update, fills);
        }

        @Override
        public SimOrderUpdate cancel(long clientOrderId) {
            return new SimOrderUpdate(clientOrderId, "", SimSide.BUY,
                SimOrderStatus.CANCELED, 0, 0, 0, "canceled");
        }
    }
}
