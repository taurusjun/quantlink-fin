package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.StrategyPnlMapper;
import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strategy-level PnL from strategy orders/trades and current positions.
 *
 * totalPnl = cash flow from trades + market value of positions - fees.
 * It assumes positions for the strategy's instruments belong to that strategy;
 * shared-instrument strategies should add an explicit position ownership key.
 */
@Service
public class StrategyPnlService {
    public record Snapshot(double cashFlow, double marketValue, double fees,
                           double pnl, List<Map<String, Object>> positions) {
    }

    private final StrategyPnlMapper mapper;
    private final StrategyPositionMapper positionMapper;
    private final MarketDataService marketData;

    public StrategyPnlService(StrategyPnlMapper mapper, StrategyPositionMapper positionMapper,
                              MarketDataService marketData) {
        this.mapper = mapper;
        this.positionMapper = positionMapper;
        this.marketData = marketData;
    }

    public Snapshot snapshot(String strategyId) {
        double cashFlow = 0;
        double fees = 0;
        for (Map<String, Object> trade : mapper.listStrategyTrades(strategyId)) {
            double price = number(trade.get("price"));
            int qty = integer(trade.get("qty"));
            double multiplier = number(trade.get("multiplier"), 1);
            String side = String.valueOf(trade.get("side"));
            double value = price * qty * multiplier;
            cashFlow += "B".equalsIgnoreCase(side) ? -value : value;
            fees += number(trade.get("fee"));
        }

        double marketValue = 0;
        List<Map<String, Object>> positions = new ArrayList<>();
        for (Map<String, Object> position : positionMapper.listByStrategy(strategyId)) {
            String instrumentId = String.valueOf(position.get("instrument_id"));
            int longQty = integer(position.get("long_qty"));
            int shortQty = integer(position.get("short_qty"));
            int net = longQty - shortQty;
            if (net == 0) continue;
            double avg = number(position.get("avg_price"));
            double multiplier = number(position.get("multiplier"), 1);
            String counterparty = position.get("counterparty_id") == null
                ? null : String.valueOf(position.get("counterparty_id"));
            String exchange = position.get("exchange") == null
                ? null : String.valueOf(position.get("exchange"));
            MarketDataService.Tick tick = counterparty != null && exchange != null
                ? marketData.tick(counterparty, exchange, instrumentId)
                : null;
            // No global-instrument fallback: a quote from another venue must
            // not be used as this strategy's mark. Missing scoped tick marks
            // at cost (zero unrealized) rather than inventing a price.
            double last = tick == null || tick.lastPrice() <= 0 ? avg : tick.lastPrice();
            double value = net * last * multiplier;
            marketValue += value;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("instrumentId", instrumentId);
            row.put("netQty", net);
            row.put("avgPrice", avg);
            row.put("lastPrice", last);
            row.put("multiplier", multiplier);
            row.put("marketValue", value);
            positions.add(row);
        }
        return new Snapshot(cashFlow, marketValue, fees,
            cashFlow + marketValue - fees, positions);
    }

    public double totalPnl(String strategyId) {
        return snapshot(strategyId).pnl();
    }

    private static double number(Object value) {
        return number(value, 0);
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
