package com.quantlink.fin.control.aeron;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.market.CtpSnapshotService;
import com.quantlink.fin.sbe.CtpOrderSnapshotDecoder;
import com.quantlink.fin.sbe.CtpTradeSnapshotDecoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Consumes CTP ReqQryOrder/ReqQryTrade snapshots. The empty-id message is the
 * end-of-snapshot marker and triggers an atomic replacement.
 */
@Component
public class CtpSnapshotConsumer {
    private static final Logger log = LoggerFactory.getLogger(CtpSnapshotConsumer.class);

    private final CtpSnapshotService snapshots;
    private final boolean enabled;
    private final String aeronDir;
    private final Map<String, List<CtpSnapshotService.OrderRow>> orders = new HashMap<>();
    private final Map<String, List<CtpSnapshotService.TradeRow>> trades = new HashMap<>();
    private Aeron aeron;
    private Subscription orderSubscription;
    private Subscription tradeSubscription;
    private Subscription guoshengOrderSubscription;
    private Subscription guoshengTradeSubscription;
    private Subscription simnow7x24OrderSubscription;
    private Subscription simnow7x24TradeSubscription;
    private Thread worker;
    private volatile boolean running;

    public CtpSnapshotConsumer(CtpSnapshotService snapshots,
                               @Value("${qf.aeron.enabled:false}") boolean enabled,
                               @Value("${qf.aeron.dir:}") String aeronDir) {
        this.snapshots = snapshots;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) return;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
            aeron = Aeron.connect(context);
            orderSubscription = aeron.addSubscription(
                AeronStreams.CHANNEL, AeronStreams.CTP_ORDER_SNAPSHOT);
            tradeSubscription = aeron.addSubscription(
                AeronStreams.CHANNEL, AeronStreams.CTP_TRADE_SNAPSHOT);
            guoshengOrderSubscription = aeron.addSubscription(
                AeronStreams.CHANNEL, AeronStreams.GUOSHENG_ORDER_SNAPSHOT);
            guoshengTradeSubscription = aeron.addSubscription(
                AeronStreams.CHANNEL, AeronStreams.GUOSHENG_TRADE_SNAPSHOT);
            simnow7x24OrderSubscription = aeron.addSubscription(
                AeronStreams.CHANNEL, AeronStreams.SIMNOW7X24_ORDER_SNAPSHOT);
            simnow7x24TradeSubscription = aeron.addSubscription(
                AeronStreams.CHANNEL, AeronStreams.SIMNOW7X24_TRADE_SNAPSHOT);
            running = true;
            worker = new Thread(this::run, "qf-ctp-snapshots");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running) {
            orderSubscription.poll(this::onOrder, 10);
            guoshengOrderSubscription.poll(this::onOrder, 10);
            tradeSubscription.poll(this::onTrade, 10);
            guoshengTradeSubscription.poll(this::onTrade, 10);
            simnow7x24OrderSubscription.poll(this::onOrder, 10);
            simnow7x24TradeSubscription.poll(this::onTrade, 10);
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void onOrder(org.agrona.DirectBuffer buffer, int offset, int length,
                         io.aeron.logbuffer.Header header) {
        try {
            CtpOrderSnapshotDecoder decoder = new CtpOrderSnapshotDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            String account = trim(decoder.accountId());
            if (decoder.clientOrderId() == 0 && trim(decoder.instrumentId()).isEmpty()) {
                applyOrders(account, decoder.timestamp());
            } else {
                orders.computeIfAbsent(account, ignored -> new ArrayList<>()).add(
                    new CtpSnapshotService.OrderRow(
                        decoder.clientOrderId(), trim(decoder.instrumentId()),
                        trim(decoder.exchangeId()), trim(decoder.orderSysId()),
                        decoder.status().name(), decoder.price(), decoder.qty(),
                        decoder.filledQty(), decoder.remainingQty(),
                        trim(decoder.tradingDay())));
            }
        } catch (RuntimeException ex) {
            log.warn("[ctp-snapshot] order: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.ctp_snapshot_consumer"));
        }
    }

    private void onTrade(org.agrona.DirectBuffer buffer, int offset, int length,
                         io.aeron.logbuffer.Header header) {
        try {
            CtpTradeSnapshotDecoder decoder = new CtpTradeSnapshotDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            String account = trim(decoder.accountId());
            if (trim(decoder.tradeId()).isEmpty()) {
                applyTrades(account, decoder.timestamp());
            } else {
                trades.computeIfAbsent(account, ignored -> new ArrayList<>()).add(
                    new CtpSnapshotService.TradeRow(
                        decoder.clientOrderId(), trim(decoder.tradeId()),
                        trim(decoder.instrumentId()), trim(decoder.exchangeId()),
                        decoder.side() == com.quantlink.fin.sbe.Side.BUY ? "B" : "S",
                        decoder.price(), decoder.qty(), trim(decoder.tradingDay())));
            }
        } catch (RuntimeException ex) {
            log.warn("[ctp-snapshot] trade: {}", ex.getMessage(), QuantLinkLog.event("fin.control.order.ctp_snapshot_consumer"));
        }
    }

    private void applyOrders(String account, long timestamp) {
        List<CtpSnapshotService.OrderRow> rows = orders.remove(account);
        // The end-of-snapshot sentinel must publish an empty authoritative set
        // too; otherwise an account with zero open orders never records state.
        snapshots.replaceOrders(account, rows == null ? List.of() : rows, timestamp);
    }

    private void applyTrades(String account, long timestamp) {
        List<CtpSnapshotService.TradeRow> rows = trades.remove(account);
        snapshots.replaceTrades(account, rows == null ? List.of() : rows, timestamp);
    }

    private static String trim(String value) {
        int end = 0;
        while (end < value.length() && value.charAt(end) != 0) end++;
        return value.substring(0, end).trim();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (!AeronWorker.stop(worker, 5000, log, "ctp-snapshot")) return;
        if (orderSubscription != null) orderSubscription.close();
        if (tradeSubscription != null) tradeSubscription.close();
        if (guoshengOrderSubscription != null) guoshengOrderSubscription.close();
        if (guoshengTradeSubscription != null) guoshengTradeSubscription.close();
        if (simnow7x24OrderSubscription != null) simnow7x24OrderSubscription.close();
        if (simnow7x24TradeSubscription != null) simnow7x24TradeSubscription.close();
        if (aeron != null) aeron.close();
    }
}
