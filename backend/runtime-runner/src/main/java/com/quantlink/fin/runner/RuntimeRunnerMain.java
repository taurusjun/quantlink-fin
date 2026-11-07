package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.engine.RuntimeEngine;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.runtime.strategy.Strategy;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Long-running strategy process. It polls the control plane for market data and
 * authoritative positions, runs the same RuntimeEngine used by tests, and
 * submits semantic order intents back to the control plane. The control plane
 * owns ORS routing, account selection and CTP offset resolution.
 */
public final class RuntimeRunnerMain {
    public static void main(String[] args) throws Exception {
        Path configPath = null;
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) {
                configPath = Path.of(args[++i]);
            } else if ("--strategy".equals(args[i]) && i + 1 < args.length) {
                configPath = Path.of(args[++i] + ".properties");
            }
        }
        if (configPath == null) {
            System.err.println("usage: runtime-runner --config <strategy.properties>");
            System.exit(2);
        }
        RunnerConfig config = RunnerConfig.load(configPath);
        ControlPlaneClient controlPlane = new ControlPlaneClient(config);
        Portfolio portfolio = new Portfolio(config.initialCash());
        Strategy strategy = StrategyFactory.create(config);
        RuntimeEngine engine = new RuntimeEngine(portfolio, List.of(), List.of(strategy),
            new ThrottledOrderSink(new HttpOrderSink(controlPlane), config.orderThrottleMillis()));
        engine.start();

        System.out.println("[runner] strategy=" + config.strategyId()
            + " type=" + config.strategyType()
            + " ors=" + config.orsId()
            + " account=" + config.accountId()
            + " controlPlane=" + config.controlPlaneUrl());

        Runtime.getRuntime().addShutdownHook(new Thread(engine::stop, "qf-runner-shutdown"));

        Map<String, Long> lastTimestamp = new HashMap<>();
        long nextPositionRefresh = 0;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                long now = System.currentTimeMillis();
                if (now >= nextPositionRefresh) {
                    refreshPositions(portfolio, controlPlane);
                    nextPositionRefresh = now + config.positionRefreshMillis();
                }
                for (ControlPlaneClient.Tick tick : controlPlane.ticks()) {
                    if (tick.instrumentId() == null || tick.instrumentId().isBlank()) {
                        continue;
                    }
                    long previous = lastTimestamp.getOrDefault(tick.instrumentId(), 0L);
                    if (tick.timestampMs() <= previous) {
                        continue;
                    }
                    lastTimestamp.put(tick.instrumentId(), tick.timestampMs());
                    engine.onMarketData(toMessage(tick));
                }
                Thread.sleep(config.pollMillis());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                System.err.println("[runner] " + Instant.now() + " " + ex.getMessage());
                Thread.sleep(Math.max(500, config.pollMillis()));
            }
        }
        engine.stop();
    }

    private static void refreshPositions(Portfolio portfolio, ControlPlaneClient controlPlane) {
        try {
            List<ControlPlaneClient.Position> positions = controlPlane.positions();
            portfolio.clearPositions();
            for (ControlPlaneClient.Position position : positions) {
                portfolio.replacePosition(position.instrumentId(), position.netQty(), position.avgPrice());
            }
        } catch (Exception ex) {
            System.err.println("[runner] position refresh failed: " + ex.getMessage());
        }
    }

    private static MarketDataMessage toMessage(ControlPlaneClient.Tick tick) {
        double bid = tick.bidPrice() > 0 ? tick.bidPrice() : tick.lastPrice();
        double ask = tick.askPrice() > 0 ? tick.askPrice() : tick.lastPrice();
        return new MarketDataMessage(
            tick.instrumentId(),
            tick.timestampMs() * 1_000_000L,
            tick.lastPrice(),
            0,
            0,
            new double[]{bid, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.bidQty()), 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.askQty()), 0, 0, 0, 0},
            "simulated".equals(tick.source()) || "fixed".equals(tick.source())
        );
    }

    private record HttpOrderSink(ControlPlaneClient client)
        implements com.quantlink.fin.runtime.strategy.OrderSink {
        @Override
        public void send(OrderIntent intent) {
            try {
                client.submit(intent);
            } catch (Exception ex) {
                System.err.println("[runner] order rejected: " + ex.getMessage());
            }
        }
    }

    /**
     * Strategies such as simple hedging legitimately produce the same intent on
     * every tick. Throttle by instrument+side so a runner cannot flood the
     * control plane while the previous order is still working.
     */
    private static final class ThrottledOrderSink implements com.quantlink.fin.runtime.strategy.OrderSink {
        private final com.quantlink.fin.runtime.strategy.OrderSink delegate;
        private final long throttleMillis;
        private final Map<String, Long> lastSent = new ConcurrentHashMap<>();

        private ThrottledOrderSink(com.quantlink.fin.runtime.strategy.OrderSink delegate,
                                   long throttleMillis) {
            this.delegate = delegate;
            this.throttleMillis = throttleMillis;
        }

        @Override
        public void send(OrderIntent intent) {
            String key = intent.instrumentId() + ":" + intent.side();
            long now = System.currentTimeMillis();
            Long previous = lastSent.get(key);
            if (previous != null && now - previous < throttleMillis) {
                return;
            }
            lastSent.put(key, now);
            delegate.send(intent);
        }
    }
}
