package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyExecutionMapper {
    boolean strategyActive(@Param("strategyId") String strategyId);

    int countOpenOrders(@Param("strategyId") String strategyId);

    int netTradedQty(@Param("strategyId") String strategyId);

    Long nextOrderId();

    int insertOrder(@Param("clientOrderId") long clientOrderId,
                    @Param("accountId") String accountId,
                    @Param("instrumentId") String instrumentId,
                    @Param("side") String side,
                    @Param("price") double price,
                    @Param("qty") int qty,
                    @Param("strategyId") String strategyId,
                    @Param("tradingDay") String tradingDay);

    int updateOrderFill(@Param("status") String status,
                        @Param("filledQty") int filledQty,
                        @Param("clientOrderId") long clientOrderId);

    int insertTrade(@Param("tradeId") String tradeId,
                    @Param("accountId") String accountId,
                    @Param("tradingDay") String tradingDay,
                    @Param("clientOrderId") long clientOrderId,
                    @Param("instrumentId") String instrumentId,
                    @Param("side") String side,
                    @Param("price") double price,
                    @Param("qty") int qty);

    int upsertPositionNet(@Param("accountId") String accountId,
                          @Param("instrumentId") String instrumentId,
                          @Param("longQty") int longQty,
                          @Param("shortQty") int shortQty,
                          @Param("avgPrice") double avgPrice);

    Integer configInt(@Param("strategyId") String strategyId,
                      @Param("key") String key);

    List<Map<String, Object>> listStaleOrders(@Param("orderTtlSeconds") long orderTtlSeconds);

    int cancelOrder(@Param("clientOrderId") long clientOrderId);

    int updateOrderStatus(@Param("status") String status,
                          @Param("clientOrderId") long clientOrderId);
}
