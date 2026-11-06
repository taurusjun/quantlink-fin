package com.quantlink.fin.telemetry;

import java.time.Instant;
import java.util.Map;

public sealed interface TelemetryEvent permits
    TelemetryEvent.MarketDataTick,
    TelemetryEvent.OrderEvent,
    TelemetryEvent.TradeEvent,
    TelemetryEvent.StrategyMetric,
    TelemetryEvent.GatewayHealth,
    TelemetryEvent.AccountSnapshot,
    TelemetryEvent.PositionSnapshot {

    String table();

    String toJson();

    record MarketDataTick(
        Instant ts,
        String instrumentId,
        double lastPrice,
        long volume,
        double openInterest,
        boolean synthetic,
        double bid1,
        int bid1Qty,
        double ask1,
        int ask1Qty,
        String source
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "market_data_ticks";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "instrument_id", Json.str(instrumentId),
                "last_price", Json.num(lastPrice),
                "volume", Long.toString(volume),
                "open_interest", Json.num(openInterest),
                "synthetic", synthetic ? "1" : "0",
                "bid1", Json.num(bid1),
                "bid1_qty", Integer.toString(bid1Qty),
                "ask1", Json.num(ask1),
                "ask1_qty", Integer.toString(ask1Qty),
                "source", Json.str(source)
            );
        }
    }

    record OrderEvent(
        Instant ts,
        long clientOrderId,
        String accountId,
        String instrumentId,
        String side,
        String orderType,
        String status,
        double price,
        int qty,
        int filledQty,
        String reason,
        String source
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "order_events";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "client_order_id", Long.toString(clientOrderId),
                "account_id", Json.str(accountId),
                "instrument_id", Json.str(instrumentId),
                "side", Json.str(side),
                "order_type", Json.str(orderType),
                "status", Json.str(status),
                "price", Json.num(price),
                "qty", Integer.toString(qty),
                "filled_qty", Integer.toString(filledQty),
                "reason", Json.str(reason),
                "source", Json.str(source)
            );
        }
    }

    record TradeEvent(
        Instant ts,
        String tradeId,
        long clientOrderId,
        String instrumentId,
        String side,
        double price,
        int qty,
        String source
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "trade_events";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "trade_id", Json.str(tradeId),
                "client_order_id", Long.toString(clientOrderId),
                "instrument_id", Json.str(instrumentId),
                "side", Json.str(side),
                "price", Json.num(price),
                "qty", Integer.toString(qty),
                "source", Json.str(source)
            );
        }
    }

    record StrategyMetric(
        Instant ts,
        String strategyId,
        String metric,
        double value,
        Map<String, String> tags
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "strategy_metrics";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "strategy_id", Json.str(strategyId),
                "metric", Json.str(metric),
                "value", Json.num(value),
                "tags", Json.map(tags)
            );
        }
    }

    record GatewayHealth(
        Instant ts,
        String gatewayId,
        String state,
        long lastTickAgeMs,
        long queueDepth,
        String message
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "gateway_health";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "gateway_id", Json.str(gatewayId),
                "state", Json.str(state),
                "last_tick_age_ms", Long.toString(lastTickAgeMs),
                "queue_depth", Long.toString(queueDepth),
                "message", Json.str(message)
            );
        }
    }

    record AccountSnapshot(
        Instant ts,
        String accountId,
        double balance,
        double available,
        double margin,
        double commission
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "account_snapshots";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "account_id", Json.str(accountId),
                "balance", Json.num(balance),
                "available", Json.num(available),
                "margin", Json.num(margin),
                "commission", Json.num(commission)
            );
        }
    }

    record PositionSnapshot(
        Instant ts,
        String accountId,
        String instrumentId,
        int longQty,
        int shortQty,
        double avgPrice
    ) implements TelemetryEvent {
        @Override
        public String table() {
            return "position_snapshots";
        }

        @Override
        public String toJson() {
            return Json.object(
                "ts", Json.ts(ts),
                "account_id", Json.str(accountId),
                "instrument_id", Json.str(instrumentId),
                "long_qty", Integer.toString(longQty),
                "short_qty", Integer.toString(shortQty),
                "avg_price", Json.num(avgPrice)
            );
        }
    }
}
