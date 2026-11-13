package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.CtpSnapshotMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Replaces the CTP query snapshot atomically for one account. */
@Service
public class CtpSnapshotService {
    public record OrderRow(long clientOrderId, String instrumentId, String exchangeId,
                           String orderSysId, String status, double price, int qty,
                           int filledQty, int remainingQty, String tradingDay) {
    }

    public record TradeRow(long clientOrderId, String tradeId, String instrumentId,
                           String exchangeId, String side, double price, int qty,
                           String tradingDay) {
    }

    private final CtpSnapshotMapper mapper;

    public CtpSnapshotService(CtpSnapshotMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public void replaceOrders(String accountId, List<OrderRow> rows, long snapshotAtNanos) {
        mapper.deleteOrders(accountId);
        // CTP may return the same client order id more than once (e.g. a
        // re-query during a state transition). The snapshot table is keyed by
        // (account_id, client_order_id), so keep the last observation.
        java.util.Map<Long, OrderRow> unique = new java.util.LinkedHashMap<>();
        for (OrderRow row : rows) unique.put(row.clientOrderId(), row);
        for (OrderRow row : unique.values()) {
            mapper.insertOrder(accountId, row.clientOrderId(), row.instrumentId(),
                row.exchangeId(), row.orderSysId(), row.status(), row.price(), row.qty(),
                row.filledQty(), row.remainingQty(), row.tradingDay(), snapshotAtNanos);
        }
        mapper.upsertState(accountId, "ORDERS", snapshotAtNanos);
    }

    @Transactional
    public void replaceTrades(String accountId, List<TradeRow> rows, long snapshotAtNanos) {
        mapper.deleteTrades(accountId);
        java.util.Map<String, TradeRow> unique = new java.util.LinkedHashMap<>();
        for (TradeRow row : rows) {
            unique.put(row.tradeId().isEmpty()
                ? row.clientOrderId() + ":" + row.qty() : row.tradeId(), row);
        }
        for (TradeRow row : unique.values()) {
            mapper.insertTrade(accountId, row.clientOrderId(), row.tradeId(),
                row.instrumentId(), row.exchangeId(), row.side(), row.price(), row.qty(),
                row.tradingDay(), snapshotAtNanos);
        }
        mapper.upsertState(accountId, "TRADES", snapshotAtNanos);
    }
}
