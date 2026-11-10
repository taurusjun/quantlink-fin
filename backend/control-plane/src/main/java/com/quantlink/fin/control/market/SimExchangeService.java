package com.quantlink.fin.control.market;
import java.util.List;

import com.quantlink.fin.control.ledger.ExecutionLedgerService;
import com.quantlink.fin.control.mapper.SimExchangeMapper;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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
        List<FillView> fills
    ) {
    }

    private final boolean enabled;
    private final SimExchangeMapper orders;
    private final ExecutionLedgerService executionLedger;
    private final Map<String, SimExchange> exchanges = new ConcurrentHashMap<>();

    public SimExchangeService(@Value("${qf.sim.enabled:true}") boolean enabled,
                              SimExchangeMapper orders,
                              ExecutionLedgerService executionLedger) {
        this.enabled = enabled;
        this.orders = orders;
        this.executionLedger = executionLedger;
    }

    public void onTick(MarketDataService.Tick tick) {
        double bid = tick.bidPrice() > 0 ? tick.bidPrice() : tick.lastPrice();
        double ask = tick.askPrice() > 0 ? tick.askPrice() : tick.lastPrice();
        SimMarketData data = new SimMarketData(
            tick.instrumentId(),
            new double[]{bid, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.bidQty()), 0, 0, 0, 0},
            new double[]{ask, 0, 0, 0, 0},
            new int[]{Math.max(0, tick.askQty()), 0, 0, 0, 0}
        );
        for (SimExchange exchange : exchanges.values()) {
            for (SimExchange.SimResult result : exchange.updateMarketData(data)) {
                applyRestingResult(result);
            }
        }
    }

    private SimExchange exchange(String accountId) {
        String key = accountId == null || accountId.isBlank() ? "SIMVENUE-001" : accountId;
        return exchanges.computeIfAbsent(key, ignored -> new SimExchange(1_000_000, 0.0001));
    }

    private void applyRestingResult(SimExchange.SimResult result) {
        if (!enabled || result.fills().isEmpty()) {
            return;
        }
        long clientOrderId = result.update().clientOrderId();
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) {
            return;
        }
        String accountId = String.valueOf(order.get("account_id"));
        String instrumentId = String.valueOf(order.get("instrument_id"));
        String side = String.valueOf(order.get("side"));
        String offset = String.valueOf(order.get("offset_flag"));
        orders.incrementFill(result.update().status().name(), result.update().filledQty(), clientOrderId);
        applyFills(clientOrderId, result.fills());
    }

    /** Apply immediate submit fills. */
    public void applyImmediateFills(long clientOrderId, List<FillView> fills) {
        if (!enabled || fills == null || fills.isEmpty()) return;
        int index = 0;
        for (FillView fill : fills) {
            executionLedger.applyTrade(
                "STR-" + clientOrderId + "-" + (++index), clientOrderId, null,
                fill.side(), fill.price(), fill.qty(), "");
        }
    }

    /** Apply fill economics through the single execution ledger. */
    public void applyFills(long clientOrderId, List<SimFill> fills) {
        if (!enabled || fills == null || fills.isEmpty()) return;
        int index = 0;
        for (SimFill fill : fills) {
            executionLedger.applyTrade(
                "SIM-" + clientOrderId + "-T" + (++index) + "-" + fill.timestampNanos(),
                clientOrderId, fill.instrumentId(),
                fill.side() == SimSide.BUY ? "B" : "S", fill.price(), fill.qty(),
                fill.requestId());
        }
    }

    private void applyPosition(String accountId, String instrumentId, String side,
                               String offset, int qty) {
        Map<String, Object> position = orders.findPositionState(accountId, instrumentId);
        int todayLong = position == null ? 0 : ((Number) position.get("today_long")).intValue();
        int todayShort = position == null ? 0 : ((Number) position.get("today_short")).intValue();
        int yesterdayLong = position == null ? 0 : ((Number) position.get("yesterday_long")).intValue();
        int yesterdayShort = position == null ? 0 : ((Number) position.get("yesterday_short")).intValue();
        int remaining = qty;
        if ("B".equals(side)) {
            if ("OPEN".equals(offset)) {
                todayLong += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayShort = Math.max(0, todayShort - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayShort = Math.max(0, yesterdayShort - qty);
            } else {
                int closeToday = Math.min(remaining, todayShort);
                todayShort -= closeToday;
                remaining -= closeToday;
                yesterdayShort = Math.max(0, yesterdayShort - remaining);
            }
        } else {
            if ("OPEN".equals(offset)) {
                todayShort += qty;
            } else if ("CLOSE_TODAY".equals(offset)) {
                todayLong = Math.max(0, todayLong - qty);
            } else if ("CLOSE_YESTERDAY".equals(offset)) {
                yesterdayLong = Math.max(0, yesterdayLong - qty);
            } else {
                int closeToday = Math.min(remaining, todayLong);
                todayLong -= closeToday;
                remaining -= closeToday;
                yesterdayLong = Math.max(0, yesterdayLong - remaining);
            }
        }
        int longQty = todayLong + yesterdayLong;
        int shortQty = todayShort + yesterdayShort;
        double avg = exchange(accountId).position(instrumentId).avgPrice();
        orders.upsertPosition(accountId, instrumentId, longQty, shortQty,
            todayLong, todayShort, yesterdayLong, yesterdayShort, avg, avg, avg);
    }

    public void applyFillPosition(String accountId, String instrumentId, String side,
                                  String offset, int qty) {
        applyPosition(accountId, instrumentId, side, offset, qty);
    }

    public Result submit(String accountId, String instrumentId, String side, double price, int qty) {
        return submit(accountId, instrumentId, side, price, qty, "DAY", 0);
    }

    public Result submit(String accountId, String instrumentId, String side, double price,
                         int qty, String timeInForce, long clientOrderId) {
        if (!enabled) {
            return new Result(false, "DISABLED", 0, qty, 0, List.of());
        }
        SimTimeInForce tif = switch (timeInForce == null ? "DAY" : timeInForce.toUpperCase()) {
            case "FAK" -> SimTimeInForce.FAK;
            case "FOK" -> SimTimeInForce.FOK;
            case "IOC" -> SimTimeInForce.IOC;
            default -> SimTimeInForce.DAY;
        };
        SimExchange.SimResult result = exchange(accountId).submitOrder(new SimOrderRequest(
            clientOrderId, instrumentId,
            "B".equalsIgnoreCase(side) ? SimSide.BUY : SimSide.SELL,
            price, qty, false, tif, "", "", accountId, "OPEN"
        ), System.nanoTime());
        return new Result(true, result.update().status().name(),
            result.update().filledQty(), result.update().remainingQty(), result.update().avgPrice(),
            result.fills().stream().map(f -> new FillView(f.price(), f.qty(),
                f.side() == SimSide.BUY ? "B" : "S")).toList());
    }

    public SimOrderUpdate cancel(String accountId, long clientOrderId) {
        return exchange(accountId).cancel(clientOrderId);
    }

    public SimExchange.SimPosition position(String accountId, String instrumentId) {
        return exchange(accountId).position(instrumentId);
    }

    public SimExchange.SimAccount account(String accountId) {
        return exchange(accountId).account();
    }

    public boolean enabled() {
        return enabled;
    }
}
