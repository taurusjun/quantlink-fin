package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.aeron.AeronHarness;
import com.quantlink.fin.aeron.OrderUpdateEnvelope;
import com.quantlink.fin.aeron.TradeEnvelope;
import com.quantlink.fin.aeron.VenueExecutionCodec;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.panel.TradingSessions;
import com.quantlink.fin.sbe.CancelRequestV2Encoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderCodec;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import com.quantlink.fin.venue.SimVenueGateway;
import io.aeron.Publication;
import io.aeron.Subscription;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class VolRevReservationTest implements VolRevEngine.Orders {
    private static final String ACCOUNT = "SIMVENUE-001";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 24);
    private static final String IPC = "aeron:ipc";
    private static final String CONFIG = """
        {"volReversion":{"chains":[{"underlying":"ag2702","maxLots":4},{"underlying":"ag2703"}],
        "lotQty":5,"maxLotsPerContract":5,"maxLotsTotal":6}}
        """;

    private final VolRevEngine engine = new VolRevEngine("vol", VolRevConfig.parse(CONFIG),
        List.of(spec("ag2702"), spec("ag2703")), new TradingDayClock(List.of(DAY)), this,
        (code, instrument, message) -> {});
    private final OptionQuotingStrategy a = leg("ag2702", "C8000");
    private final OptionQuotingStrategy b = leg("ag2702", "P8000");
    private final OptionQuotingStrategy c = leg("ag2703", "C8000");
    private long seq;
    private Runnable duringSubmit = () -> {};
    private Publication orders;
    private String account = ACCOUNT;

    private static VolRevEngine.ChainSpec spec(String id) {
        return new VolRevEngine.ChainSpec(id, "ag", DAY.plusDays(60), 1, 15, 15,
            List.of(new TradingSessions.Phase("DAY", LocalTime.of(9, 0), LocalTime.of(15, 0), true)));
    }

    private OptionQuotingStrategy leg(String id, String suffix) {
        return engine.register(engine.managerOf(id), VolRevEngine.optionTerm(id + suffix, id));
    }

    @Override
    public double alignPrice(String instrumentId, Side side, double price) {
        return price;
    }

    @Override
    public long submit(OrderIntent intent) {
        duringSubmit.run();
        long id = ++seq;
        if (orders != null) {
            UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
            int len = SimOrderCodec.encodeRequest(new SimOrderRequest(id, intent.instrumentId(),
                SimSide.BUY, intent.price(), intent.qty(), false, SimTimeInForce.FAK, "req-" + id,
                "vol", account, intent.offset()), buffer, 0);
            assertTrue(orders.offer(buffer, 0, len) >= 0);
        }
        return id;
    }

    private long open(OptionQuotingStrategy leg, int qty) {
        return engine.send(leg.manager, leg, VolRevEngine.Kind.ENTRY, leg.code(), 1, qty, "OPEN", 100, null, .2);
    }

    private void room(int first, int second, int other) {
        assertEquals(first, engine.entryRoom(a), "first leg");
        assertEquals(second, engine.entryRoom(b), "sibling");
        assertEquals(other, engine.entryRoom(c), "another chain");
    }

    @Test
    void reserveBeforeSubmitAndRollbackLocalFailure() {
        duringSubmit = () -> {
            room(1, 1, 3);
            assertEquals(0, engine.entryQty(a));
            throw new IllegalStateException("local refusal");
        };
        assertEquals(0, open(a, 3));
        room(4, 4, 5);
        assertFalse(engine.entryPending(a));
    }

    @Test
    void concurrentOutstandingOrdersRespectAllLimitsEvenAfterReconfiguration() {
        long x = open(a, 3);
        room(1, 1, 3);
        assertEquals(0, open(b, 2));
        long y = open(b, 1);
        room(0, 0, 2);
        assertEquals(0, open(c, 3));
        long z = open(c, 2);
        room(0, 0, 0);
        engine.onOrderStatus(x, "NEW", 0, "");
        engine.onOrderStatus(y, "CANCELED", 0, "");
        room(1, 1, 1);
        engine.setConfig(VolRevConfig.parse(CONFIG.replace("Contract\":5", "Contract\":3")));
        room(0, 1, 1);
        engine.onOrderStatus(z, "REJECTED", 0, "");
        room(0, 1, 3);
        engine.setConfig(VolRevConfig.parse(CONFIG.replace("maxLots\":4", "maxLots\":2")));
        room(0, 0, 3);
        engine.onOrderStatus(x, "SEND_FAILED", 0, "");
        room(2, 2, 5);
    }

    @Test
    void staleUpdatesCannotReleasePendingFillsOrNextOrder() {
        long first = open(a, 3);
        engine.onOrderStatus(first, "PARTIAL", 1, "");
        engine.onOrderStatus(first, "NEW", 0, "");
        engine.onOrderStatus(first, "CANCELED", 0, "");
        room(1, 1, 3);
        engine.onOrderStatus(first, "CANCELED", 1, "");
        engine.onTrade(first, "match", a.code(), Side.BUY, 100, 1, 0);
        room(3, 3, 5);
        long next = open(a, 3);
        engine.onOrderStatus(first, "CANCELED", 1, "");
        engine.onTrade(first, "match", a.code(), Side.BUY, 100, 1, 0);
        room(0, 0, 2);
        engine.onOrderStatus(next, "EXPIRED", 0, "");
        room(3, 3, 5);
    }

    @Test
    void limitsApplyBeforeAnyConfirmationAndZeroDisablesOnlyThatChain() {
        engine.setConfig(VolRevConfig.parse(CONFIG.replace("Contract\":5", "Contract\":2")));
        long first = open(a, 1);
        room(1, 2, 2);
        assertEquals(0, engine.entryQty(a));
        assertEquals(0, open(a, 1));
        engine.onOrderStatus(first, "CANCELED", 0, "");
        engine.setConfig(VolRevConfig.parse(CONFIG.replace("maxLots\":4", "maxLots\":0")));
        room(0, 0, 5);
        assertThrows(IllegalArgumentException.class,
            () -> VolRevConfig.parse(CONFIG.replace("maxLots\":4", "maxLots\":-1")));
        assertThrows(IllegalArgumentException.class,
            () -> VolRevConfig.parse(CONFIG.replace("maxLots\":4", "maxLots\":1.5")));
    }

    @Test
    void fullFillIsNotReleasedUntilAnExitActuallyFills() {
        long id = open(a, 3);
        engine.onOrderStatus(id, "FILLED", 3, "");
        engine.onTrade(id, "x", a.code(), Side.BUY, 100, 3, 0);
        room(1, 1, 3);
        assertFalse(engine.entryPending(a));
        var lot = a.lots.getFirst();
        long exit = engine.send(a.manager, a, VolRevEngine.Kind.EXIT, a.code(), -1, 2, "CLOSE", 99, lot, .2);
        room(1, 1, 3);
        engine.onTrade(exit, "y", a.code(), Side.SELL, 99, 1, 0);
        engine.onOrderStatus(exit, "CANCELED", 1, "");
        room(2, 2, 4);
    }

    private static void await(BooleanSupplier ready) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!ready.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("SimVenue IPC timeout");
            Thread.onSpinWait();
        }
    }

    private void status(OrderUpdateEnvelope u) {
        engine.onOrderStatus(u.clientOrderId(), u.status(), u.filledQty(), u.reason());
    }

    private void fill(TradeEnvelope t) {
        engine.onTrade(t.clientOrderId(), t.tradeId(), t.instrumentId(), Side.BUY, t.price(), t.qty(), t.fee());
    }

    @Test
    void simVenueTerminalBeforeFills() {
        exerciseVenue(true);
    }

    @Test
    void simVenueFillsBeforeTerminal() {
        exerciseVenue(false);
    }

    private void exerciseVenue(boolean terminalFirst) {
        var config = new SimVenueGateway.Config("SIMVENUE", ACCOUNT, "", 0,
            IPC, 3140, IPC, 3141, IPC, 3142, IPC, 3143, IPC, 0, 2014, 2018, 4120, null, null, null);
        try (var harness = new AeronHarness();
             var venue = new SimVenueGateway(harness.aeron(), new SimExchange(1_000_000, 0), null, config);
             Publication publisher = harness.aeron().addPublication(IPC, 3140);
             Publication cancels = harness.aeron().addPublication(IPC, 3141);
             Subscription updates = harness.aeron().addSubscription(IPC, 3142);
             Subscription trades = harness.aeron().addSubscription(IPC, 3143)) {
            orders = publisher;
            await(() -> publisher.isConnected() && cancels.isConnected() && updates.isConnected() && trades.isConnected());
            venue.offerMarketData(new SimMarketData(a.code(), new double[]{98}, new int[]{10},
                new double[]{99, 100}, new int[]{1, 1}));
            long id = open(a, 4);
            assertTrue(id > 0);
            room(0, 0, 2);
            engine.onOrderStatus(id, "NEW", 0, "");
            room(0, 0, 2);
            List<OrderUpdateEnvelope> states = new ArrayList<>();
            List<TradeEnvelope> fills = new ArrayList<>();
            await(() -> {
                venue.poll(10);
                updates.poll((buf, off, len, h) -> states.add(VenueExecutionCodec.decodeOrderUpdate(buf, off)), 10);
                trades.poll((buf, off, len, h) -> fills.add(VenueExecutionCodec.decodeTrade(buf, off)), 10);
                return states.size() == 2 && fills.size() == 2;
            });
            assertEquals("PARTIAL", states.getFirst().status());
            assertEquals("CANCELED", states.getLast().status());
            assertEquals(2, states.getLast().filledQty());
            // The FAK is already gone at the venue, but the strategy has not yet seen its reports.
            var buffer = new UnsafeBuffer(new byte[2048]);
            var cancel = new CancelRequestV2Encoder().wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
                .clientOrderId(id).accountId(ACCOUNT).instrumentId(a.code()).requestId("late-cancel");
            assertTrue(cancels.offer(buffer, 0, MessageHeaderEncoder.ENCODED_LENGTH + cancel.encodedLength()) >= 0);
            List<OrderUpdateEnvelope> failures = new ArrayList<>();
            await(() -> {
                venue.poll(10);
                updates.poll((buf, off, len, h) -> failures.add(VenueExecutionCodec.decodeOrderUpdate(buf, off)), 10);
                return !failures.isEmpty();
            });
            assertTrue(failures.getFirst().reason().startsWith("CANCEL_FAILED:"));
            status(failures.getFirst());
            room(0, 0, 2);
            status(states.getFirst());
            if (terminalFirst) status(states.getLast());
            room(0, 0, 2);
            fill(fills.getLast());
            fill(fills.getLast());
            assertEquals(1, a.lotQty());
            room(0, 0, 2);
            fill(fills.getFirst());
            if (!terminalFirst) {
                room(0, 0, 2);
                status(states.getLast());
            }
            status(states.getLast());
            assertFalse(engine.entryPending(a));
            assertEquals(2, a.lotQty());
            room(2, 2, 4);
            for (String expected : List.of("CANCELED", "REJECTED")) {
                account = expected.equals("REJECTED") ? "UNBOUND" : ACCOUNT;
                assertTrue(open(b, 2) > 0);
                room(0, 0, 2);
                List<OrderUpdateEnvelope> replies = new ArrayList<>();
                await(() -> {
                    venue.poll(10);
                    updates.poll((buf, off, len, h) -> replies.add(VenueExecutionCodec.decodeOrderUpdate(buf, off)), 10);
                    return !replies.isEmpty();
                });
                assertEquals(expected, replies.getFirst().status());
                status(replies.getFirst());
                room(2, 2, 4);
            }
        }
    }
}
