package com.quantlink.fin.control.ledger;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
import com.quantlink.fin.control.market.BookPositionService;
import com.quantlink.fin.control.market.StrategyPositionService;
import com.quantlink.fin.control.telemetry.TelemetryService;
import com.quantlink.fin.telemetry.TelemetryEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Atomically applies one execution fill: trade row, fees/realised PnL ledger,
 * strategy position and account position. The consumer only decodes/publishes.
 */
@Service
public class ExecutionLedgerService {
    private static final Logger log = LoggerFactory.getLogger(ExecutionLedgerService.class);

    private final AeronOrderMapper orders;
    private final Set<String> missingFeeWarned = ConcurrentHashMap.newKeySet();
    private final InstrumentMarginMapper margins;
    private final StrategyPositionService strategyPositions;
    private final BookPositionService bookPositions;
    private final LedgerService ledger;
    private final TelemetryService telemetry;

    public ExecutionLedgerService(AeronOrderMapper orders,
                                  InstrumentMarginMapper margins,
                                  StrategyPositionService strategyPositions,
                                  BookPositionService bookPositions,
                                  LedgerService ledger,
                                  TelemetryService telemetry) {
        this.orders = orders;
        this.margins = margins;
        this.strategyPositions = strategyPositions;
        this.bookPositions = bookPositions;
        this.ledger = ledger;
        this.telemetry = telemetry;
    }

    @Transactional
    public boolean applyTrade(String tradeId, long clientOrderId, String tradeInstrument,
                              String tradeSide, double tradePrice, int tradeQty,
                              String tradeRequestId, String accountIdFromMessage) {
        Map<String, Object> order = orders.findOrder(clientOrderId);
        if (order == null) {
            // The fill is real even if the order row is missing (external fill,
            // manual trade, or a consumer that lost the order request). Record
            // it as unassigned instead of dropping it.
            recordUnassigned(tradeId, clientOrderId, tradeInstrument, tradeSide,
                tradePrice, tradeQty, accountIdFromMessage);
            return false;
        }
        String accountId = String.valueOf(order.get("account_id"));
        String instrumentId = String.valueOf(order.get("instrument_id"));
        String side = String.valueOf(order.get("side"));
        String offset = String.valueOf(order.get("offset_flag"));
        String strategyId = normalizeStrategyId(order.get("strategy_id") == null ? null
            : String.valueOf(order.get("strategy_id")));
        String tradingDay = order.get("trading_day") == null
            ? java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            : String.valueOf(order.get("trading_day"));
        // Namespace the venue trade id by account and trading day. CTP TradeID
        // is only unique within a session/day, while trades.trade_id is global.
        String storageTradeId = accountId + "|" + tradingDay + "|" + tradeId;
        double fee = feeFor(accountId, instrumentId, offset, tradePrice, tradeQty);
        int inserted = orders.insertTradeIfAbsent(
            storageTradeId, accountId, tradingDay, clientOrderId, instrumentId, side,
            tradePrice, tradeQty, fee, tradeRequestId);
        if (inserted == 0) {
            // Replayed Aeron message: already committed atomically.
            return false;
        }
        orders.reconcileOrderFillFromTrades(clientOrderId);
        double realized = realizedPnl(accountId, instrumentId, side, offset,
            tradeQty, tradePrice);
        ledger.recordFee(accountId, storageTradeId, fee);
        ledger.recordRealizedPnl(accountId, storageTradeId, realized);
        if (strategyId != null && !strategyId.isBlank()) {
            strategyPositions.applyFill(strategyId, accountId, instrumentId,
                side, offset, tradeQty, tradePrice, fee);
        }
        String bookId = string(order.get("book_id"));
        String bookType = string(order.get("book_type"));
        if (!"OPEN".equalsIgnoreCase(offset)) {
            seedLedgerFromVenue(accountId, instrumentId, side, offset, tradeQty);
            Map<String, Object> venue = orders.findVenuePosition(accountId, instrumentId);
            if (venue != null) {
                bookPositions.seedFromVenue(bookId, bookType, accountId,
                    string(order.get("counterparty_id")), string(order.get("exchange")),
                    instrumentId, venue);
            }
        }
        if (bookId != null && !"STRATEGY".equalsIgnoreCase(bookType)) {
            bookPositions.applyFill(bookId, bookType, accountId,
                string(order.get("counterparty_id")), string(order.get("exchange")),
                instrumentId, side, offset, tradeQty, tradePrice);
        }
        applyAccountPosition(accountId, instrumentId, side, offset, tradeQty, tradePrice);
        recalculateMargin(accountId, instrumentId, tradePrice);
        telemetry.write(new TelemetryEvent.TradeEvent(Instant.now(), tradeId,
            clientOrderId, instrumentId, side, tradePrice, tradeQty, "aeron"));
        return true;
    }

    /**
     * CTP positions can predate this process and therefore have no ledger row.
     * A close must be checked against venue truth first; seed the ledger only
     * when it is empty or too small for the closing side.
     */
    private void seedLedgerFromVenue(String accountId, String instrumentId, String side,
                                     String offset, int qty) {
        Map<String, Object> ledger = orders.findPositionLedger(accountId, instrumentId);
        int ledgerSide = ledger == null ? 0
            : ("B".equals(side) ? intValue(ledger.get("short_qty")) : intValue(ledger.get("long_qty")));
        if (ledgerSide >= qty) return;
        Map<String, Object> venue = orders.findVenuePosition(accountId, instrumentId);
        if (venue == null) return;
        int venueSide = "B".equals(side) ? intValue(venue.get("short_qty")) : intValue(venue.get("long_qty"));
        if (venueSide < qty) return;
        log.info("[trade] seeding ledger from venue account={} instrument={} side={} ledger={} venue={}",
            accountId, instrumentId, side, ledgerSide, venueSide, QuantLinkLog.event("fin.control.system.execution_ledger_service"));
        orders.upsertPositionLedger(accountId, instrumentId,
            intValue(venue.get("long_qty")), intValue(venue.get("short_qty")),
            intValue(venue.get("today_long")), intValue(venue.get("today_short")),
            intValue(venue.get("yesterday_long")), intValue(venue.get("yesterday_short")),
            number(venue.get("avg_price")), number(venue.get("long_avg_price")),
            number(venue.get("short_avg_price")));
    }

    private void applyAccountPosition(String accountId, String instrumentId, String side,
                                      String offset, int qty, double price) {
        Map<String, Object> position = orders.findPositionLedger(accountId, instrumentId);
        int longQty = position == null ? 0 : intValue(position.get("long_qty"));
        int shortQty = position == null ? 0 : intValue(position.get("short_qty"));
        int todayLong = position == null ? 0 : intValue(position.get("today_long"));
        int todayShort = position == null ? 0 : intValue(position.get("today_short"));
        int yesterdayLong = position == null ? 0 : intValue(position.get("yesterday_long"));
        int yesterdayShort = position == null ? 0 : intValue(position.get("yesterday_short"));
        double longAvg = position == null ? 0 : number(position.get("long_avg_price"));
        double shortAvg = position == null ? 0 : number(position.get("short_avg_price"));
        if (longAvg <= 0 && shortAvg <= 0) {
            longAvg = position == null ? 0 : number(position.get("avg_price"));
            shortAvg = longAvg;
        }
        boolean buy = "B".equals(side);
        String normalizedOffset = offset == null ? "OPEN" : offset.toUpperCase(java.util.Locale.ROOT);
        if ("OPEN".equals(normalizedOffset)) {
            if (buy) {
                longAvg = longQty == 0 ? price : (longAvg * longQty + price * qty) / (longQty + qty);
                longQty += qty;
                todayLong += qty;
            } else {
                shortAvg = shortQty == 0 ? price
                    : (shortAvg * shortQty + price * qty) / (shortQty + qty);
                shortQty += qty;
                todayShort += qty;
            }
        } else {
            int remaining = qty;
            if (buy) {
                if ("CLOSE_TODAY".equals(normalizedOffset)) {
                    close(todayShort, remaining, "today short");
                    todayShort -= remaining;
                    shortQty -= remaining;
                } else if ("CLOSE_YESTERDAY".equals(normalizedOffset)) {
                    close(yesterdayShort, remaining, "yesterday short");
                    yesterdayShort -= remaining;
                    shortQty -= remaining;
                } else {
                    int closeToday = Math.min(remaining, todayShort);
                    todayShort -= closeToday;
                    remaining -= closeToday;
                    close(yesterdayShort, remaining, "short");
                    yesterdayShort -= remaining;
                    shortQty -= qty;
                    if (shortQty < 0) {
                        throw new IllegalStateException("close exceeds short position");
                    }
                }
                shortAvg = shortQty == 0 ? 0 : shortAvg;
            } else {
                if ("CLOSE_TODAY".equals(normalizedOffset)) {
                    close(todayLong, remaining, "today long");
                    todayLong -= remaining;
                    longQty -= remaining;
                } else if ("CLOSE_YESTERDAY".equals(normalizedOffset)) {
                    close(yesterdayLong, remaining, "yesterday long");
                    yesterdayLong -= remaining;
                    longQty -= remaining;
                } else {
                    int closeToday = Math.min(remaining, todayLong);
                    todayLong -= closeToday;
                    remaining -= closeToday;
                    close(yesterdayLong, remaining, "long");
                    yesterdayLong -= remaining;
                    longQty -= qty;
                    if (longQty < 0) {
                        throw new IllegalStateException("close exceeds long position");
                    }
                }
                longAvg = longQty == 0 ? 0 : longAvg;
            }
        }
        longQty = todayLong + yesterdayLong;
        shortQty = todayShort + yesterdayShort;
        if (longQty < 0 || shortQty < 0) {
            throw new IllegalStateException("negative position after fill");
        }
        if (longQty == 0) longAvg = 0;
        if (shortQty == 0) shortAvg = 0;
        double displayAvg = longQty + shortQty == 0 ? 0
            : (longAvg * longQty + shortAvg * shortQty) / (longQty + shortQty);
        orders.upsertPositionLedger(accountId, instrumentId, longQty, shortQty,
            todayLong, todayShort, yesterdayLong, yesterdayShort, displayAvg,
            longAvg, shortAvg);
    }

    private static void close(int available, int required, String label) {
        if (required > available) {
            throw new IllegalStateException("close exceeds " + label + " position: required="
                + required + " available=" + available);
        }
    }

    private void recalculateMargin(String accountId, String pricedInstrument, double price) {
        // Margin follows the fill-derived ledger so it reacts immediately;
        // the venue snapshot remains the authoritative display position.
        List<Map<String, Object>> positions = orders.listPositionLedger(accountId);
        double total = 0;
        for (Map<String, Object> position : positions) {
            String instrument = String.valueOf(position.get("instrument_id"));
            int longQty = intValue(position.get("long_qty"));
            int shortQty = intValue(position.get("short_qty"));
            if (longQty == 0 && shortQty == 0) continue;
            Map<String, Object> rate = margins.find(accountId, instrument, "SPECULATION");
            if (rate == null) {
                // Do not silently invent a margin rate. Keep the last known
                // margin until the venue/account margin configuration exists.
                log.warn("[margin] rate missing; keeping previous margin account={} instrument={}", accountId, instrument, QuantLinkLog.event("fin.control.account.execution_ledger_service"));
                return;
            }
            Double multiplier = orders.findMultiplier(instrument);
            if (multiplier == null || multiplier <= 0) {
                throw new IllegalStateException("instrument multiplier missing: " + instrument);
            }
            double mult = multiplier;
            double mark = instrument.equals(pricedInstrument) ? price
                : number(position.get("avg_price"));
            if (mark <= 0) {
                log.warn("[margin] no mark price; keeping previous margin account={} instrument={}", accountId, instrument, QuantLinkLog.event("fin.control.account.execution_ledger_service"));
                return;
            }
            double longAvg = number(position.get("long_avg_price"));
            double shortAvg = number(position.get("short_avg_price"));
            total += marginFor(rate, longQty, longAvg > 0 ? longAvg : mark, mark, mult, true);
            total += marginFor(rate, shortQty, shortAvg > 0 ? shortAvg : mark, mark, mult, false);
        }
        orders.updateAccountMargin(accountId, total);
    }

    private static double marginFor(Map<String, Object> rate, int qty, double avg,
                                    double mark, double multiplier, boolean longSide) {
        if (qty <= 0) return 0;
        double byMoney = number(rate.get(longSide
            ? "long_margin_ratio_by_money" : "short_margin_ratio_by_money"));
        double byVolume = number(rate.get(longSide
            ? "long_margin_ratio_by_volume" : "short_margin_ratio_by_volume"));
        return qty * (multiplier * mark * byMoney + byVolume);
    }

    private double feeFor(String accountId, String instrumentId, String offset,
                          double price, int qty) {
        Map<String, Object> fee = orders.findFee(accountId, instrumentId);
        if (fee == null) {
            // A missing fee row must never block or roll back a fill. Book the
            // trade with zero fee, warn once per account/instrument pair, and
            // let the fee refresh job close the gap.
            String key = accountId + "|" + instrumentId;
            if (missingFeeWarned.add(key)) {
                log.warn("[fee] configuration missing, booking fee=0 account={} instrument={}",
                    accountId, instrumentId, QuantLinkLog.event("fin.control.system.execution_ledger_service"));
            }
            return 0;
        }
        String normalized = offset == null ? "OPEN"
            : offset.toUpperCase(java.util.Locale.ROOT);
        String bucket;
        if ("CLOSE_TODAY".equals(normalized)) {
            bucket = "close_today";
        } else if ("CLOSE".equals(normalized) || "CLOSE_YESTERDAY".equals(normalized)) {
            bucket = "close";
        } else {
            bucket = "open";
        }
        // CTP: commission = notional * ratio_by_money + volume * fee_by_volume.
        // The old code multiplied the volume fee by price*multiplier, which is
        // not the CTP definition.
        double byMoney = number(fee.get("fee_money_" + bucket));
        double byVolume = number(fee.get("fee_volume_" + bucket));
        double multiplier = number(fee.getOrDefault("multiplier", 1));
        return qty * (price * multiplier * byMoney + byVolume);
    }

    /**
     * Records a fill that has no matching order row. The trade stays visible as
     * UNASSIGNED until an operator assigns it to a book, instead of vanishing.
     */
    public void recordUnassigned(String tradeId, long clientOrderId, String instrumentId,
                                  String side, double price, int qty, String accountId) {
        String account = accountId == null ? "" : accountId.trim();
        if (account.isEmpty()) {
            recordDeadLetter(tradeId, clientOrderId, "", instrumentId, side, price, qty,
                "", "UNKNOWN_ACCOUNT", 1);
            return;
        }
        String counterparty = orders.findCounterpartyForAccount(account);
        String exchange = orders.findExchange(instrumentId);
        if (counterparty == null || counterparty.isBlank()
            || exchange == null || exchange.isBlank()) {
            recordDeadLetter(tradeId, clientOrderId, account, instrumentId, side, price, qty,
                "", "UNKNOWN_VENUE", 1);
            return;
        }
        try {
            orders.insertUnassignedTrade(tradeId, clientOrderId, account, counterparty,
                exchange, instrumentId, side, price, qty, "AERON");
            log.warn("[trade] recorded UNASSIGNED trade={} order={} account={} instrument={}",
                tradeId, clientOrderId, account, instrumentId, QuantLinkLog.event("fin.control.system.execution_ledger_service"));
        } catch (RuntimeException ex) {
            log.error("[trade] UNASSIGNED insert failed trade={}: {}", tradeId, ex.getMessage(), QuantLinkLog.event("fin.control.system.execution_ledger_service"));
            recordDeadLetter(tradeId, clientOrderId, account, instrumentId, side, price, qty,
                "", "UNASSIGNED_INSERT_FAILED", 1);
        }
    }

    /**
     * Last-resort sink: a fill that cannot be attributed or retried is written
     * to {@code trade_dlq} so it can be replayed or reconciled later.
     */
    public void recordDeadLetter(String tradeId, long clientOrderId, String accountId,
                                 String instrumentId, String side, double price, int qty,
                                 String requestId, String reason, int attempts) {
        try {
            orders.insertTradeDlq(tradeId, clientOrderId, accountId, instrumentId, side,
                price, qty, requestId, reason, attempts);
            log.error("[trade] dead-lettered trade={} reason={} attempts={}",
                tradeId, reason, attempts, QuantLinkLog.event("fin.control.system.execution_ledger_service"));
        } catch (RuntimeException ex) {
            log.error("[trade] DLQ insert failed trade={} reason={}: {}",
                tradeId, reason, ex.getMessage(), QuantLinkLog.event("fin.control.system.execution_ledger_service"));
        }
    }

    private double realizedPnl(String accountId, String instrumentId, String side,
                               String offset, int qty, double price) {
        if ("OPEN".equalsIgnoreCase(offset)) return 0;
        Map<String, Object> position = orders.findPositionLedger(accountId, instrumentId);
        if (position == null) return 0;
        int longQty = intValue(position.get("long_qty"));
        int shortQty = intValue(position.get("short_qty"));
        double longAvg = number(position.get("long_avg_price"));
        double shortAvg = number(position.get("short_avg_price"));
        if (longAvg <= 0 && shortAvg <= 0) {
            longAvg = number(position.get("avg_price"));
            shortAvg = longAvg;
        }
        boolean buy = "B".equals(side);
        int closed = buy ? Math.min(qty, shortQty) : Math.min(qty, longQty);
        if (closed <= 0) return 0;
        Double multiplier = orders.findMultiplier(instrumentId);
        if (multiplier == null || multiplier <= 0) {
            throw new IllegalStateException("instrument multiplier missing: " + instrumentId);
        }
        return (buy ? shortAvg - price : price - longAvg) * closed * multiplier;
    }

    private static String normalizeStrategyId(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        while (normalized.startsWith("\"")) normalized = normalized.substring(1);
        while (normalized.endsWith("\"")) normalized = normalized.substring(0, normalized.length() - 1);
        return normalized.isBlank() ? null : normalized;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
