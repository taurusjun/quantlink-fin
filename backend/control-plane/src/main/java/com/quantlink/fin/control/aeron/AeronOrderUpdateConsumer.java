package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.OrderUpdateDecoder;
import com.quantlink.fin.sbe.TradeDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Consumes ORS/CTP adapter order updates and trades and writes them back to
 * the control-plane database. This keeps the CTP venue visible in the UI.
 */
@Component
public class AeronOrderUpdateConsumer {
    private final JdbcTemplate jdbc;
    private final MarketDataBroadcaster broadcaster;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private Subscription updates;
    private Subscription trades;
    private final List<Subscription> updateSubscriptions = new ArrayList<>();
    private final List<Subscription> tradeSubscriptions = new ArrayList<>();
    private Thread worker;
    private volatile boolean running;

    public AeronOrderUpdateConsumer(JdbcTemplate jdbc, MarketDataBroadcaster broadcaster,
                                    @Value("${qf.aeron.enabled:false}") boolean enabled,
                                    @Value("${qf.aeron.dir:}") String aeronDir) {
        this.jdbc = jdbc;
        this.broadcaster = broadcaster;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) {
                context.aeronDirectoryName(aeronDir);
            }
            aeron = Aeron.connect(context);
            updates = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ORDER_UPDATE);
            trades = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.TRADE);
            updateSubscriptions.add(updates);
            tradeSubscriptions.add(trades);
            jdbc.queryForList("""
                SELECT DISTINCT update_stream, trade_stream FROM ors_instances WHERE update_stream > 0
                """).forEach(row -> {
                int updateStream = ((Number) row.get("update_stream")).intValue();
                int tradeStream = ((Number) row.get("trade_stream")).intValue();
                if (updateStream > 0 && updateStream != AeronStreams.ORDER_UPDATE) {
                    updateSubscriptions.add(aeron.addSubscription(AeronStreams.CHANNEL, updateStream));
                }
                if (tradeStream > 0 && tradeStream != AeronStreams.TRADE) {
                    tradeSubscriptions.add(aeron.addSubscription(AeronStreams.CHANNEL, tradeStream));
                }
            });
            running = true;
            worker = new Thread(this::run, "qf-order-updates");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            for (Subscription update : updateSubscriptions) {
            update.poll((buffer, offset, length, header) -> {
                try {
                    OrderUpdateDecoder decoder = new OrderUpdateDecoder()
                        .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                    String status = decoder.status().name();
                    String reason = decoder.reason();
                    if ("NEW".equals(status) && "ACCEPTED".equals(reason)) {
                        status = "OPEN";
                    }
                    if (reason.startsWith("CANCEL_FAILED:")) {
                        status = "CANCEL_FAILED";
                        reason = reason.substring("CANCEL_FAILED:".length());
                    }
                    jdbc.update("""
                        UPDATE orders SET status = ?, filled_qty = ?,
                            error_msg = CASE WHEN ? = '' OR ? = 'ACCEPTED' THEN error_msg ELSE ? END
                        WHERE client_order_id = ?
                        """, status, decoder.filledQty(),
                        reason, reason, reason, decoder.clientOrderId());
                    broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"order-update\"}");
                } catch (RuntimeException ex) {
                    System.err.println("[order-update] failed: " + ex.getMessage());
                    ex.printStackTrace(System.err);
                }
            }, 10);
            }
            for (Subscription tradeSubscription : tradeSubscriptions) {
            tradeSubscription.poll((buffer, offset, length, header) -> {
                try {
                    TradeDecoder decoder = new TradeDecoder()
                        .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                    applyTrade(decoder);
                } catch (RuntimeException ex) {
                    System.err.println("[trade] failed: " + ex.getMessage());
                    ex.printStackTrace(System.err);
                }
            }, 10);
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void applyTrade(TradeDecoder trade) {
        long clientOrderId = trade.clientOrderId();
        var orderRows = jdbc.queryForList(
            "SELECT account_id, instrument_id, side, offset_flag FROM orders WHERE client_order_id = ?", clientOrderId);
        if (orderRows.isEmpty()) {
            return;
        }
        String accountId = String.valueOf(orderRows.get(0).get("account_id"));
        String instrumentId = String.valueOf(orderRows.get(0).get("instrument_id"));
        String side = String.valueOf(orderRows.get(0).get("side"));
        String offset = String.valueOf(orderRows.get(0).get("offset_flag"));
        int qty = trade.qty();
        int inserted = jdbc.update("""
            INSERT INTO trades (trade_id, client_order_id, instrument_id, side, price, qty, fee)
            VALUES (?, ?, ?, ?, ?, ?, 0)
            ON CONFLICT (trade_id) DO NOTHING
            """, trade.tradeId(), clientOrderId, instrumentId, side, trade.price(), qty);
        if (inserted == 0) {
            // Replayed Aeron message: the trade is already in the ledger.
            // Do not apply it to the position a second time.
            return;
        }
        var positionRows = jdbc.queryForList("""
            SELECT long_qty, short_qty, today_long, today_short,
                   yesterday_long, yesterday_short, avg_price FROM positions
            WHERE account_id = ? AND instrument_id = ?
            """, accountId, instrumentId);
        int longQty = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("long_qty")).intValue();
        int shortQty = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("short_qty")).intValue();
        int todayLong = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("today_long")).intValue();
        int todayShort = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("today_short")).intValue();
        int yesterdayLong = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("yesterday_long")).intValue();
        int yesterdayShort = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("yesterday_short")).intValue();
        double avg = positionRows.isEmpty() ? 0 : ((Number) positionRows.get(0).get("avg_price")).doubleValue();
        if ("B".equals(side)) {
            int closed = Math.min(qty, shortQty);
            shortQty -= closed;
            int opened = qty - closed;
            if (opened > 0) {
                avg = longQty == 0 ? trade.price()
                    : (avg * longQty + trade.price() * opened) / (longQty + opened);
                longQty += opened;
            }
        } else {
            int closed = Math.min(qty, longQty);
            longQty -= closed;
            int opened = qty - closed;
            if (opened > 0) {
                avg = shortQty == 0 ? trade.price()
                    : (avg * shortQty + trade.price() * opened) / (shortQty + opened);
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
        jdbc.update("""
            INSERT INTO positions (account_id, instrument_id, long_qty, short_qty,
                                   today_long, today_short, yesterday_long, yesterday_short,
                                   avg_price, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                long_qty = EXCLUDED.long_qty, short_qty = EXCLUDED.short_qty,
                today_long = EXCLUDED.today_long, today_short = EXCLUDED.today_short,
                yesterday_long = EXCLUDED.yesterday_long, yesterday_short = EXCLUDED.yesterday_short,
                avg_price = EXCLUDED.avg_price, updated_at = now()
            """, accountId, instrumentId, longQty, shortQty,
            todayLong, todayShort, yesterdayLong, yesterdayShort, avg);
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"trade\"}");
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
        updateSubscriptions.forEach(Subscription::close);
        tradeSubscriptions.forEach(Subscription::close);
        if (aeron != null) aeron.close();
    }
}
