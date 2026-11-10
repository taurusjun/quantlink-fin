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

    @Test
    void flattensOnceInsideTheCloseWindow() {
        RecordingGateway gateway = new RecordingGateway();
        Portfolio portfolio = new Portfolio(1_000_000);
        portfolio.applyFill("ag2612", Side.BUY, 11800, 2, 0);

        CloseoutGuard guard = new CloseoutGuard("TEST-STRAT");
        long now = System.currentTimeMillis();
        guard.check(now, portfolio, gateway, 3, id -> new CloseoutGuard.Quote(11799, 11801));
        guard.check(now, portfolio, gateway, 3, id -> new CloseoutGuard.Quote(11799, 11801));

        assertEquals(1, gateway.submitted.size(), "closeout must fire once per session");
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
        Portfolio portfolio = new Portfolio(1_000_000);
        portfolio.applyFill("ag2612", Side.BUY, 11800, 2, 0);

        CloseoutGuard guard = new CloseoutGuard("TEST-STRAT");
        guard.check(System.currentTimeMillis(), portfolio, gateway, 3,
            id -> new CloseoutGuard.Quote(11799, 11801));
        assertEquals(0, gateway.submitted.size());

        gateway.inWindow = true;
        guard.check(System.currentTimeMillis(), portfolio, gateway, 3, id -> null);
        assertEquals(0, gateway.submitted.size(), "no scoped quote means no invented price");
    }
}
