package com.quantlink.fin.runner;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Low-overhead hot-path metrics. Recording is lock-free; percentile
 * calculation and logging run on the state/metrics thread only.
 */
public final class RunnerMetrics {
    private static final Logger log = LoggerFactory.getLogger(RunnerMetrics.class);

    private static final int WINDOW = 4096;
    private final String strategyId;
    private final AtomicLongArray tickToDecision = new AtomicLongArray(WINDOW);
    private final AtomicLongArray decisionToOrder = new AtomicLongArray(WINDOW);
    private final AtomicLong tickIndex = new AtomicLong();
    private final AtomicLong orderIndex = new AtomicLong();
    private final AtomicLong ticks = new AtomicLong();
    private final AtomicLong orders = new AtomicLong();
    private final AtomicLong backpressure = new AtomicLong();
    private final AtomicLong queueDepth = new AtomicLong();
    private final AtomicLong controlPlaneLagMs = new AtomicLong();
    private volatile long decisionStartNanos = System.nanoTime();

    public RunnerMetrics(String strategyId) {
        this.strategyId = strategyId;
    }

    public void beginDecision() {
        decisionStartNanos = System.nanoTime();
    }

    public void recordTickToDecision(long tickTimestampNanos) {
        if (tickTimestampNanos <= 0) return;
        long now = System.nanoTime();
        if (now > tickTimestampNanos) {
            tickToDecision.set((int) (tickIndex.getAndIncrement() % WINDOW), now - tickTimestampNanos);
            ticks.incrementAndGet();
        }
    }

    public void recordDecision(long tickTimestampNanos) {
        recordTickToDecision(tickTimestampNanos);
    }

    public void recordOrder(long startNanos) {
        long now = System.nanoTime();
        if (now > startNanos) {
            decisionToOrder.set((int) (orderIndex.getAndIncrement() % WINDOW), now - startNanos);
            orders.incrementAndGet();
        }
    }

    public long decisionStartNanos() {
        return decisionStartNanos;
    }

    public void recordBackpressure(long value) {
        backpressure.set(Math.max(0, value));
    }

    public void recordQueueDepth(long value) {
        queueDepth.set(Math.max(0, value));
    }

    public void recordControlPlaneLag(long value) {
        controlPlaneLagMs.set(Math.max(0, value));
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategyId", strategyId);
        out.put("ticks", ticks.get());
        out.put("orders", orders.get());
        out.put("tickToDecisionP50Ns", percentile(tickToDecision, ticks.get(), 0.50));
        out.put("tickToDecisionP99Ns", percentile(tickToDecision, ticks.get(), 0.99));
        out.put("tickToDecisionMaxNs", max(tickToDecision, ticks.get()));
        out.put("decisionToOrderP50Ns", percentile(decisionToOrder, orders.get(), 0.50));
        out.put("decisionToOrderP99Ns", percentile(decisionToOrder, orders.get(), 0.99));
        out.put("decisionToOrderMaxNs", max(decisionToOrder, orders.get()));
        out.put("aeronBackpressure", backpressure.get());
        out.put("runnerQueueDepth", queueDepth.get());
        out.put("controlPlaneLagMs", controlPlaneLagMs.get());
        return out;
    }

    public void log() {
        log.info("[metrics] {}", snapshot(), QuantLinkLog.event("fin.runner.system.runner_metrics"));
    }

    private static long percentile(AtomicLongArray values, long count, double p) {
        int size = (int) Math.min(count, WINDOW);
        if (size <= 0) return 0;
        long[] copy = new long[size];
        for (int i = 0; i < size; i++) copy[i] = values.get(i);
        Arrays.sort(copy);
        int index = (int) Math.min(size - 1, Math.max(0, Math.ceil(p * size) - 1));
        return copy[index];
    }

    private static long max(AtomicLongArray values, long count) {
        int size = (int) Math.min(count, WINDOW);
        long max = 0;
        for (int i = 0; i < size; i++) max = Math.max(max, values.get(i));
        return max;
    }
}
