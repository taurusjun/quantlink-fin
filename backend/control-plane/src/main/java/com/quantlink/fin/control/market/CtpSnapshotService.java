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
        for (OrderRow row : rows) {
            mapper.insertOrder(accountId, row.clientOrderId(), row.instrumentId(),
                row.exchangeId(), row.orderSysId(), row.status(), row.price(), row.qty(),
                row.filledQty(), row.remainingQty(), row.tradingDay(), snapshotAtNanos);
        }
        mapper.upsertState(accountId, "ORDERS", snapshotAtNanos);
    }

    @Transactional
    public void replaceTrades(String accountId, List<TradeRow> rows, long snapshotAtNanos) {
        mapper.deleteTrades(accountId);
        for (TradeRow row : rows) {
            mapper.insertTrade(accountId, row.clientOrderId(), row.tradeId(),
                row.instrumentId(), row.exchangeId(), row.side(), row.price(), row.qty(),
                row.tradingDay(), snapshotAtNanos);
        }
        mapper.upsertState(accountId, "TRADES", snapshotAtNanos);
    }
}
