package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CloseoutGuardTest {
    private static final class RecordingGateway implements OrderGateway {
        final List<OrderIntent> submitted = new ArrayList<>();
        boolean inWindow = true;

        @Override
        public Long submit(OrderIntent intent) {
            submitted.add(intent);
            return 1L;
        }

        @Override
        public boolean cancel(long clientOrderId) {
            return true;
        }

        @Override
        public List<Map<String, Object>> openOrders() {
            return List.of();
        }

        @Override
        public List<ControlPlaneClient.Position> positions() {
            return List.of();
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public boolean nearSessionEnd(String instrumentId, int minutesBefore, long nowMillis) {
            return inWindow;
        }

        @Override
        public void close() {
        }
    }

    private static List<Portfolio.Position> longPosition() {
        return List.of(new Portfolio.Position("ag2612", 2, 11800));
    }

    @Test
    void queuesOnceInsideTheCloseWindowAndSubmitsOnDrain() {
        RecordingGateway gateway = new RecordingGateway();
        CloseoutGuard guard = new CloseoutGuard("TEST-STRAT", gateway, () -> 3,
            id -> new CloseoutGuard.Quote(11799, 11801));

        long now = System.currentTimeMillis();
        guard.evaluate(now, longPosition());
        guard.evaluate(now, longPosition());

        assertEquals(1, guard.pending().size(), "closeout must queue once per session");
        assertEquals(0, gateway.submitted.size(),
            "submission stays on the strategy thread, not the guard thread");

        assertEquals(1, guard.drain());
        OrderIntent intent = gateway.submitted.get(0);
        assertEquals(Side.SELL, intent.side());
        assertEquals("CLOSE", intent.offset());
        assertEquals(2, intent.qty());
        assertEquals(11799.0, intent.price(), 1e-9);
    }

    @Test
    void doesNothingOutsideTheWindowOrWithoutAQuote() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.inWindow = false;
        CloseoutGuard guard = new CloseoutGuard("TEST-STRAT", gateway, () -> 3,
            id -> new CloseoutGuard.Quote(11799, 11801));

        guard.evaluate(System.currentTimeMillis(), longPosition());
        assertEquals(0, guard.pending().size());

        gateway.inWindow = true;
        CloseoutGuard noQuote = new CloseoutGuard("TEST-STRAT", gateway, () -> 3, id -> null);
        noQuote.evaluate(System.currentTimeMillis(), longPosition());
        assertEquals(0, noQuote.pending().size(), "no scoped quote means no invented price");

        CloseoutGuard disabled = new CloseoutGuard("TEST-STRAT", gateway, () -> 0,
            id -> new CloseoutGuard.Quote(11799, 11801));
        disabled.evaluate(System.currentTimeMillis(), longPosition());
        assertEquals(0, disabled.pending().size(), "minutesBefore <= 0 disables closeout");
    }
}
