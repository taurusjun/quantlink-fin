package com.quantlink.fin.control.market;

import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class SimExchangeService {
    public record FillView(double price, int qty, String side) {
    }

    public record Result(
        boolean enabled,
        String status,
        int filledQty,
        int remainingQty,
        double avgPrice,
        java.util.List<FillView> fills
    ) {
    }

    private final boolean enabled;
    private final SimExchange exchange = new SimExchange(1_000_000, 0.0001);

    public SimExchangeService(@Value("${qf.sim.enabled:true}") boolean enabled) {
        this.enabled = enabled;
    }

    public void onTick(MarketDataService.Tick tick) {
        double bid = tick.bidPrice() > 0 ? tick.bidPrice() : tick.lastPrice();
        double ask = tick.askPrice() > 0 ? tick.askPrice() : tick.lastPrice();
        exchange.updateMarketData(new SimMarketData(
            tick.instrumentId(),
            new double[]{bid, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.bidQty()), 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.askQty()), 0, 0, 0, 0}
        ));
    }

    public Result submit(String accountId, String instrumentId, String side, double price, int qty) {
        if (!enabled) {
            return new Result(false, "DISABLED", 0, qty, 0, java.util.List.of());
        }
        SimExchange.SimResult result = exchange.submitOrder(new SimOrderRequest(
            0, instrumentId,
            "B".equalsIgnoreCase(side) ? SimSide.BUY : SimSide.SELL,
            price, qty, false, SimTimeInForce.DAY
        ), System.nanoTime());
        return new Result(true, result.update().status().name(),
            result.update().filledQty(), result.update().remainingQty(), result.update().avgPrice(),
            result.fills().stream().map(f -> new FillView(f.price(), f.qty(),
                f.side() == SimSide.BUY ? "B" : "S")).toList());
    }

    public SimExchange.SimPosition position(String instrumentId) {
        return exchange.position(instrumentId);
    }

    public SimExchange.SimAccount account() {
        return exchange.account();
    }

    public boolean enabled() {
        return enabled;
    }
}
