package com.quantlink.fin.control.api;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Hands stress requests to the strategy that owns the position and its results back to the page
 * (docs/architecture/33 §8). In memory only: a request nobody answered in time is worthless, and
 * this process computes nothing itself.
 */
@Component
public class StressBroker {
    /** A strategy polls again within a second of its last poll ending; longer than this, it is not there. */
    static final long LIVE_MS = 30_000;
    private static final int MAX_WAITING = 20;

    /** What the strategy receives. */
    public record Request(String requestId, String chainId, double forwardPct, double atm, double skew,
                          double curvature, boolean stickyStrike) {
    }

    private static final class Strategy {
        final BlockingQueue<Request> requests = new LinkedBlockingQueue<>(MAX_WAITING);
        volatile long lastPollAt;
    }

    private final Map<String, Strategy> strategies = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Map<String, Object>>> waiting = new ConcurrentHashMap<>();

    /** The strategy has asked for work recently, so a request would be picked up. */
    boolean online(String strategyId, long nowMs) {
        Strategy strategy = strategies.get(strategyId);
        return strategy != null && nowMs - strategy.lastPollAt <= LIVE_MS;
    }

    /** @return the strategy's result, or null when it did not answer in time */
    Map<String, Object> ask(String strategyId, Request request, long timeoutMs) throws InterruptedException {
        Strategy strategy = strategies.computeIfAbsent(strategyId, id -> new Strategy());
        CompletableFuture<Map<String, Object>> answer = new CompletableFuture<>();
        waiting.put(request.requestId(), answer);
        try {
            if (!strategy.requests.offer(request)) return null;
            return answer.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException ex) {
            return null;
        } finally {
            strategy.requests.remove(request);
            waiting.remove(request.requestId());
        }
    }

    /** The strategy's long poll: its next request, or null after {@code waitMs}. */
    Request next(String strategyId, long waitMs) throws InterruptedException {
        Strategy strategy = strategies.computeIfAbsent(strategyId, id -> new Strategy());
        strategy.lastPollAt = System.currentTimeMillis();
        try {
            return strategy.requests.poll(waitMs, TimeUnit.MILLISECONDS);
        } finally {
            strategy.lastPollAt = System.currentTimeMillis();
        }
    }

    /** @return false when nobody waits for this result any more */
    boolean answer(String requestId, Map<String, Object> result) {
        CompletableFuture<Map<String, Object>> answer = waiting.get(requestId);
        return answer != null && answer.complete(result);
    }
}
