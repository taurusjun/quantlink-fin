package com.quantlink.fin.control.ledger;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.market.StrategyPositionService;
import com.quantlink.fin.control.telemetry.TelemetryService;
import com.quantlink.fin.telemetry.TelemetryEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;

/**
 * Atomically applies one execution fill: trade row, fees/realised PnL ledger,
 * strategy position and account position. The consumer only decodes/publishes.
 */
@Service
public class ExecutionLedgerService {
    private final AeronOrderMapper orders;
    private final StrategyPositionService strategyPositions;
    private final LedgerService ledger;
    private final TelemetryService telemetry;

    public ExecutionLedgerService(AeronOrderMapper orders,
                                  StrategyPositionService strategyPositions,
                                  LedgerService ledger,
                                  TelemetryService telemetry) {
        this.orders = orders;
        this.strategyPositions = strategyPositions;
        this.ledger = ledger;
        this.telemetry = telemetry;
    }

    @Transactional
    public boolean applyTrade(String tradeId, long clientOrderId, String tradeInstrument,
                              String tradeSide, double tradePrice, int tradeQty,
                              String tradeRequestId) {
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) return false;
        String accountId = String.valueOf(order.get("account_id"));
        String instrumentId = String.valueOf(order.get("instrument_id"));
        String side = String.valueOf(order.get("side"));
        String offset = String.valueOf(order.get("offset_flag"));
        String strategyId = order.get("strategy_id") == null ? null
            : String.valueOf(order.get("strategy_id"));
        String tradingDay = order.get("trading_day") == null
            ? java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            : String.valueOf(order.get("trading_day"));
        // Namespace the venue trade id by account and trading day. CTP TradeID
        // is only unique within a session/day, while trades.trade_id is global.
        String storageTradeId = accountId + "|" + tradingDay + "|" + tradeId;
        double fee = feeFor(accountId, instrumentId, side, tradePrice, tradeQty);
        int inserted = orders.insertTradeIfAbsent(
            storageTradeId, accountId, tradingDay, clientOrderId, instrumentId, side,
            tradePrice, tradeQty, fee, tradeRequestId);
        if (inserted == 0) {
            // Replayed Aeron message: already committed atomically.
            return false;
        }
        orders.reconcileOrderFillFromTrades(clientOrderId);
        double realized = realizedPnl(accountId, instrumentId, side, tradeQty, tradePrice);
        ledger.recordFee(accountId, storageTradeId, fee);
        ledger.recordRealizedPnl(accountId, storageTradeId, realized);
        if (strategyId != null && !strategyId.isBlank()) {
            strategyPositions.applyFill(strategyId, accountId, instrumentId,
                side, offset, tradeQty, tradePrice);
        }
        applyAccountPosition(accountId, instrumentId, side, offset, tradeQty, tradePrice);
        telemetry.write(new TelemetryEvent.TradeEvent(Instant.now(), tradeId,
            clientOrderId, instrumentId, side, tradePrice, tradeQty, "aeron"));
        return true;
    }

    private void applyAccountPosition(String accountId, String instrumentId, String side,
                                      String offset, int qty, double price) {
        Map<String, Object> position = orders.findPosition(accountId, instrumentId);
        int longQty = position == null ? 0 : intValue(position.get("long_qty"));
        int shortQty = position == null ? 0 : intValue(position.get("short_qty"));
        int todayLong = position == null ? 0 : intValue(position.get("today_long"));
        int todayShort = position == null ? 0 : intValue(position.get("today_short"));
        int yesterdayLong = position == null ? 0 : intValue(position.get("yesterday_long"));
        int yesterdayShort = position == null ? 0 : intValue(position.get("yesterday_short"));
        double avg = position == null ? 0 : number(position.get("avg_price"));
        if ("B".equals(side)) {
            int closed = Math.min(qty, shortQty);
            shortQty -= closed;
            int opened = qty - closed;
            if (opened > 0) {
                avg = longQty == 0 ? price
                    : (avg * longQty + price * opened) / (longQty + opened);
                longQty += opened;
            }
        } else {
            int closed = Math.min(qty, longQty);
            longQty -= closed;
            int opened = qty - closed;
            if (opened > 0) {
                avg = shortQty == 0 ? price
                    : (avg * shortQty + price * opened) / (shortQty + opened);
                shortQty += opened;
            }
        }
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
        longQty = todayLong + yesterdayLong;
        shortQty = todayShort + yesterdayShort;
        orders.upsertPosition(accountId, instrumentId, longQty, shortQty,
            todayLong, todayShort, yesterdayLong, yesterdayShort, avg);
    }

    private double feeFor(String accountId, String instrumentId, String side,
                          double price, int qty) {
        Map<String, Object> fee = orders.findFee(accountId, instrumentId);
        if (fee == null) return 0;
        double money = number(fee.get("B".equals(side) ? "fee_money_buy" : "fee_money_sell"));
        double volume = number(fee.get("B".equals(side) ? "fee_volume_buy" : "fee_volume_sell"));
        double multiplier = number(fee.getOrDefault("multiplier", 1));
        return Math.abs(money + volume * price * multiplier) * qty;
    }

    private double realizedPnl(String accountId, String instrumentId, String side,
                               int qty, double price) {
        Map<String, Object> position = orders.findPosition(accountId, instrumentId);
        if (position == null) return 0;
        int longQty = intValue(position.get("long_qty"));
        int shortQty = intValue(position.get("short_qty"));
        double avg = number(position.get("avg_price"));
        int closed = "B".equals(side) ? Math.min(qty, shortQty) : Math.min(qty, longQty);
        if (closed <= 0 || avg <= 0) return 0;
        Double multiplier = orders.findMultiplier(instrumentId);
        double mult = multiplier == null || multiplier <= 0 ? 1 : multiplier;
        return ("B".equals(side) ? avg - price : price - avg) * closed * mult;
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
