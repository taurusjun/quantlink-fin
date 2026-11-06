package com.quantlink.fin.runtime.risk;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.portfolio.Portfolio;

public final class RiskEngine {
    public record Limits(int maxOrderQty, int maxPosition, double maxPriceDeviationPct) {
        public Limits {
            if (maxOrderQty <= 0 || maxPosition <= 0 || maxPriceDeviationPct <= 0) {
                throw new IllegalArgumentException("limits must be positive");
            }
        }
    }

    public record Result(boolean allowed, String reason) {
        public static Result ok() {
            return new Result(true, "");
        }

        public static Result reject(String reason) {
            return new Result(false, reason);
        }
    }

    private final Limits limits;

    public RiskEngine(Limits limits) {
        this.limits = limits;
    }

    public Result check(OrderIntent intent, Portfolio portfolio, MarketDataMessage marketData) {
        if (intent.qty() > limits.maxOrderQty()) {
            return Result.reject("max order qty exceeded");
        }
        Portfolio.Position position = portfolio.position(intent.instrumentId());
        int projected = position.netQty() + (intent.side() == com.quantlink.fin.runtime.order.Side.BUY
            ? intent.qty() : -intent.qty());
        if (Math.abs(projected) > limits.maxPosition()) {
            return Result.reject("max position exceeded");
        }
        if (!intent.market() && marketData != null && marketData.lastPrice() > 0) {
            double deviation = Math.abs(intent.price() - marketData.lastPrice()) / marketData.lastPrice();
            if (deviation > limits.maxPriceDeviationPct()) {
                return Result.reject("price deviation exceeded");
            }
        }
        return Result.ok();
    }
}
