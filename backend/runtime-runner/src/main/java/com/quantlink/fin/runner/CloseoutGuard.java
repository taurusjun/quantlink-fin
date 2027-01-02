package com.quantlink.fin.runner;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;
import com.quantlink.fin.runtime.order.TimeInForce;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntSupplier;

/**
 * P0-06b: closeout belongs to the trading host, not to a management-plane timer.
 *
 * <p>Detection runs on its own daemon thread so the strategy loop never pays for
 * session/clock/quote checks. The actual order is handed to the strategy thread
 * through a queue, because an Aeron publication has exactly one writer and the
 * strategy loop owns it.</p>
 *
 * <p>The control-plane scheduler stays as a backstop for strategies whose
 * runner is down.</p>
 */
public final class CloseoutGuard implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(CloseoutGuard.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** Best bid/ask for an instrument, or null when no scoped quote exists. */
    public record Quote(double bid, double ask) {
    }

    private final String strategyId;
    private final OrderGateway gateway;
    private final IntSupplier minutesBefore;
    private final Function<String, Quote> quoteLookup;
    private final AtomicReference<List<Portfolio.Position>> positions = new AtomicReference<>(List.of());
    private final Queue<OrderIntent> pending = new ConcurrentLinkedQueue<>();
    private final Set<String> fired = new HashSet<>();
    private volatile boolean running;
    private Thread worker;

    public CloseoutGuard(String strategyId, OrderGateway gateway,
                         IntSupplier minutesBefore, Function<String, Quote> quoteLookup) {
        this.strategyId = strategyId;
        this.gateway = gateway;
        this.minutesBefore = minutesBefore;
        this.quoteLookup = quoteLookup;
    }

    public void start() {
        running = true;
        worker = new Thread(this::loop, "qf-closeout");
        worker.setDaemon(true);
        worker.start();
    }

    /** Called by the strategy loop at most once per second. */
    public void updatePositions(List<Portfolio.Position> open) {
        positions.set(open == null ? List.of() : List.copyOf(open));
    }

    /**
     * Called by the strategy loop every iteration. The queue is empty in the
     * steady state, so this is a no-op; only an actual closeout pays for the
     * order submission (single Aeron writer preserved).
     */
    public int drain() {
        int submitted = 0;
        OrderIntent intent;
        while ((intent = pending.poll()) != null) {
            try {
                gateway.submit(intent);
                submitted++;
            } catch (Exception ex) {
                log.error("[closeout] local flatten failed strategy={} instrument={}: {}", strategyId, intent.instrumentId(), ex.getMessage(), QuantLinkLog.event("fin.runner.system.closeout_guard"));
            }
        }
        return submitted;
    }

    private void loop() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                evaluate(System.currentTimeMillis(), positions.get());
            } catch (Exception ex) {
                log.error("[closeout] evaluation failed: {}", ex.getMessage(), QuantLinkLog.event("fin.runner.system.closeout_guard"));
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Pure decision step: enqueues at most one close per instrument per day. */
    void evaluate(long nowMillis, List<Portfolio.Position> open) {
        int minutes = minutesBefore.getAsInt();
        if (minutes <= 0 || open.isEmpty()) return;
        LocalDate today = LocalDate.now(ZONE);
        for (Portfolio.Position position : open) {
            int net = position.netQty();
            if (net == 0) continue;
            String instrument = position.instrumentId();
            if (!gateway.nearSessionEnd(instrument, minutes, nowMillis)) continue;
            String key = instrument + ":" + today;
            if (fired.contains(key)) continue;
            Quote quote = quoteLookup.apply(instrument);
            if (quote == null) {
                // No scoped quote: never invent a price for a closeout. The
                // control-plane backstop still owns this case.
                log.warn("[closeout] no scoped tick, deferring instrument={}", instrument, QuantLinkLog.event("fin.runner.system.closeout_guard"));
                continue;
            }
            Side side = net > 0 ? Side.SELL : Side.BUY;
            double raw = net > 0 ? quote.bid() : quote.ask();
            if (raw <= 0) {
                log.warn("[closeout] no book side, deferring instrument={}", instrument, QuantLinkLog.event("fin.runner.system.closeout_guard"));
                continue;
            }
            double price = gateway.alignPrice(instrument, side, raw);
            pending.add(new OrderIntent(strategyId, instrument, side, price,
                Math.abs(net), false, TimeInForce.FAK, "CLOSE"));
            fired.add(key);
            log.warn("[closeout] queued flatten strategy={} instrument={} qty={} side={} price={}", strategyId, instrument, Math.abs(net), side, price, QuantLinkLog.event("fin.runner.system.closeout_guard"));
        }
    }

    @Override
    public void close() {
        running = false;
        if (worker != null) worker.interrupt();
    }

    /** Test/ops hook: positions currently known to the guard. */
    List<OrderIntent> pending() {
        return new ArrayList<>(pending);
    }
}
