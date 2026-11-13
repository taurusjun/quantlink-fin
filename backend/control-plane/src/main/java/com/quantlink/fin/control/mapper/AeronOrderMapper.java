package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface AeronOrderMapper {
    List<Map<String, Object>> listRoutes();

    List<Map<String, Object>> listActiveStreams();

    List<Integer> listMdStreams();

    List<Integer> listActiveOrderStreams();

    Map<String, Object> findRunningRoute(@Param("accountId") String accountId);

    int applyOrderUpdate(@Param("status") String status,
                         @Param("filledQty") int filledQty,
                         @Param("reason") String reason,
                         @Param("clientOrderId") long clientOrderId,
                         @Param("requestId") String requestId,
                         @Param("eventTimestamp") long eventTimestamp,
                         @Param("sequence") long sequence,
                         @Param("exchangeOrderId") String exchangeOrderId);

    Map<String, Object> findOrder(@Param("clientOrderId") long clientOrderId);

    int insertTradeIfAbsent(@Param("tradeId") String tradeId,
                            @Param("accountId") String accountId,
                            @Param("tradingDay") String tradingDay,
                            @Param("clientOrderId") long clientOrderId,
                            @Param("instrumentId") String instrumentId,
                            @Param("side") String side,
                            @Param("price") double price,
                            @Param("qty") int qty,
                            @Param("fee") double fee,
                            @Param("requestId") String requestId);

    Map<String, Object> findFee(@Param("accountId") String accountId,
                                @Param("instrumentId") String instrumentId);

    int reconcileOrderFillFromTrades(@Param("clientOrderId") long clientOrderId);

    int applyFee(@Param("accountId") String accountId,
                 @Param("fee") double fee);

    int applyCashDelta(@Param("accountId") String accountId,
                       @Param("amount") double amount);

    Double findMultiplier(@Param("instrumentId") String instrumentId);

    int insertLedgerEntry(@Param("accountId") String accountId,
                          @Param("tradeId") String tradeId,
                          @Param("entryType") String entryType,
                          @Param("direction") String direction,
                          @Param("ledgerAccount") String ledgerAccount,
                          @Param("amount") double amount,
                          @Param("description") String description);

    List<Map<String, Object>> listLedger(@Param("accountId") String accountId,
                                         @Param("limit") int limit);

    List<Map<String, Object>> listTradesByAccount(@Param("accountId") String accountId,
                                                  @Param("limit") int limit);

    List<Map<String, Object>> listSettlements(@Param("accountId") String accountId,
                                              @Param("limit") int limit);

    List<Map<String, Object>> listPositions(@Param("accountId") String accountId);

    List<Map<String, Object>> listPositionLedger(@Param("accountId") String accountId);

    int countOpenOrdersByAccount(@Param("accountId") String accountId);

    long tradedQtyByAccount(@Param("accountId") String accountId,
                            @Param("tradingDay") String tradingDay);

    int grossPositionByAccount(@Param("accountId") String accountId);

    int updateAccountMargin(@Param("accountId") String accountId,
                            @Param("margin") double margin);

    int upsertConsumerPosition(@Param("consumer") String consumer,
                               @Param("streamId") int streamId,
                               @Param("position") long position);

    int insertConsumerFailure(@Param("consumer") String consumer,
                              @Param("streamId") int streamId,
                              @Param("eventType") String eventType,
                              @Param("eventKey") String eventKey,
                              @Param("payload") String payload,
                              @Param("error") String error);

    int resolveConsumerFailure(@Param("eventType") String eventType,
                               @Param("eventKey") String eventKey);

    List<Map<String, Object>> listConsumerPositions();

    Map<String, Object> findSettlement(@Param("accountId") String accountId,
                                       @Param("tradingDay") int tradingDay);

    int insertSettlement(@Param("accountId") String accountId,
                         @Param("tradingDay") int tradingDay,
                         @Param("totalPnl") double totalPnl,
                         @Param("margin") double margin,
                         @Param("detailsJson") String detailsJson);

    int insertOrderFromAeron(@Param("clientOrderId") long clientOrderId,
                             @Param("requestId") String requestId,
                             @Param("strategyId") String strategyId,
                             @Param("accountId") String accountId,
                             @Param("instrumentId") String instrumentId,
                             @Param("side") String side,
                             @Param("offsetFlag") String offsetFlag,
                             @Param("price") double price,
                             @Param("qty") int qty,
                             @Param("venue") String venue,
                             @Param("orsId") String orsId,
                             @Param("routeId") String routeId,
                             @Param("fencingToken") long fencingToken,
                             @Param("deploymentId") long deploymentId,
                             @Param("deploymentGeneration") long deploymentGeneration,
                             @Param("orderEpoch") long orderEpoch,
                             @Param("tradingDay") String tradingDay);

    int markRejectedUpdate(@Param("clientOrderId") long clientOrderId,
                           @Param("status") String status,
                           @Param("reason") String reason);

    Map<String, Object> findPositionLedger(@Param("accountId") String accountId,
                                     @Param("instrumentId") String instrumentId);

    Map<String, Object> findVenuePosition(@Param("accountId") String accountId,
                                          @Param("instrumentId") String instrumentId);

    int upsertPositionLedger(@Param("accountId") String accountId,
                       @Param("instrumentId") String instrumentId,
                       @Param("longQty") int longQty,
                       @Param("shortQty") int shortQty,
                       @Param("todayLong") int todayLong,
                       @Param("todayShort") int todayShort,
                       @Param("yesterdayLong") int yesterdayLong,
                       @Param("yesterdayShort") int yesterdayShort,
                       @Param("avgPrice") double avgPrice,
                       @Param("longAvgPrice") double longAvgPrice,
                       @Param("shortAvgPrice") double shortAvgPrice);

    String findExchange(@Param("instrumentId") String instrumentId);

    String findCounterpartyForAccount(@Param("accountId") String accountId);

    int insertUnassignedTrade(@Param("tradeId") String tradeId,
                              @Param("clientOrderId") long clientOrderId,
                              @Param("accountId") String accountId,
                              @Param("counterpartyId") String counterpartyId,
                              @Param("exchange") String exchange,
                              @Param("instrumentId") String instrumentId,
                              @Param("side") String side,
                              @Param("price") double price,
                              @Param("qty") int qty,
                              @Param("source") String source);

    int insertTradeDlq(@Param("tradeId") String tradeId,
                       @Param("clientOrderId") long clientOrderId,
                       @Param("accountId") String accountId,
                       @Param("instrumentId") String instrumentId,
                       @Param("side") String side,
                       @Param("price") double price,
                       @Param("qty") int qty,
                       @Param("requestId") String requestId,
                       @Param("reason") String reason,
                       @Param("attempts") int attempts);
}
