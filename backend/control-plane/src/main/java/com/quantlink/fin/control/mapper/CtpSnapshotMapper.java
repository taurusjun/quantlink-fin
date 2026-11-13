package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Mapper
public interface CtpSnapshotMapper {
    int deleteOrders(@Param("accountId") String accountId);

    int insertOrder(@Param("accountId") String accountId,
                    @Param("clientOrderId") long clientOrderId,
                    @Param("instrumentId") String instrumentId,
                    @Param("exchangeId") String exchangeId,
                    @Param("orderSysId") String orderSysId,
                    @Param("status") String status,
                    @Param("price") double price,
                    @Param("qty") int qty,
                    @Param("filledQty") int filledQty,
                    @Param("remainingQty") int remainingQty,
                    @Param("tradingDay") String tradingDay,
                    @Param("snapshotAt") long snapshotAtNanos);

    int deleteTrades(@Param("accountId") String accountId);

    int insertTrade(@Param("accountId") String accountId,
                    @Param("clientOrderId") long clientOrderId,
                    @Param("tradeId") String tradeId,
                    @Param("instrumentId") String instrumentId,
                    @Param("exchangeId") String exchangeId,
                    @Param("side") String side,
                    @Param("price") double price,
                    @Param("qty") int qty,
                    @Param("tradingDay") String tradingDay,
                    @Param("snapshotAt") long snapshotAtNanos);

    int upsertState(@Param("accountId") String accountId,
                    @Param("kind") String kind,
                    @Param("snapshotAt") long snapshotAtNanos);

    Instant latestState(@Param("accountId") String accountId,
                        @Param("kind") String kind);

    String latestTradingDay(@Param("accountId") String accountId);

    List<Map<String, Object>> listCtpOpenOrders(@Param("accountId") String accountId);

    List<Map<String, Object>> listLocalOpenOrders(@Param("accountId") String accountId);

    List<Map<String, Object>> listCtpTrades(@Param("accountId") String accountId,
                                            @Param("tradingDay") String tradingDay,
                                            @Param("since") Instant since);

    List<String> listTradeBaseline(@Param("accountId") String accountId,
                                   @Param("tradingDay") String tradingDay);

    int insertTradeBaseline(@Param("accountId") String accountId,
                            @Param("tradingDay") String tradingDay,
                            @Param("tradeId") String tradeId);

    List<Map<String, Object>> listLocalTrades(@Param("accountId") String accountId,
                                              @Param("tradingDay") String tradingDay,
                                              @Param("since") Instant since);
}
