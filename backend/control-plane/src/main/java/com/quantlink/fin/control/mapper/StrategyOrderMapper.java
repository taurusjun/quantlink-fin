package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyOrderMapper {
    boolean strategyActive(@Param("strategyId") String strategyId);

    Map<String, Object> findStrategyBinding(@Param("strategyId") String strategyId);

    Map<String, Object> findRunningOrsById(@Param("orsId") String orsId);

    Map<String, Object> findRunningOrsByAccount(@Param("accountId") String accountId);

    Map<String, Object> findInstrument(@Param("instrumentId") String instrumentId);

    Map<String, Object> findPosition(@Param("accountId") String accountId,
                                     @Param("instrumentId") String instrumentId);

    int countOpenOrders(@Param("strategyId") String strategyId);

    int netTradedQty(@Param("strategyId") String strategyId);

    int countOrders(@Param("strategyId") String strategyId,
                    @Param("tradingDay") String tradingDay);

    int tradedQty(@Param("strategyId") String strategyId,
                  @Param("tradingDay") String tradingDay);

    Double findDailyPnl(@Param("strategyId") String strategyId);

    String findSystemState(@Param("key") String key);

    Map<String, Object> findDuplicateOrder(@Param("strategyId") String strategyId,
                                           @Param("instrumentId") String instrumentId,
                                           @Param("side") String side,
                                           @Param("price") double price);

    Long nextOrderId();

    int insertOrder(@Param("row") Map<String, Object> row);

    int updateOrderStatus(@Param("clientOrderId") long clientOrderId,
                          @Param("status") String status,
                          @Param("filledQty") Integer filledQty);

    List<Map<String, Object>> listOpenOrders(@Param("strategyId") String strategyId);

    Map<String, Object> findOrder(@Param("clientOrderId") long clientOrderId);

    Integer configInt(@Param("strategyId") String strategyId, @Param("key") String key);

    Map<String, Object> findStrategyAccount(@Param("strategyId") String strategyId);

    int countOpenOrdersByAccount(@Param("accountId") String accountId);

    long tradedQtyByAccount(@Param("accountId") String accountId,
                            @Param("tradingDay") String tradingDay);

    int grossPositionByAccount(@Param("accountId") String accountId);
}
