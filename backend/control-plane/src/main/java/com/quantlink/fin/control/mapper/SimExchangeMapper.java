package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface SimExchangeMapper {
    Map<String, Object> findOrder(@Param("clientOrderId") long clientOrderId);

    int incrementFill(@Param("status") String status,
                      @Param("filledQty") int filledQty,
                      @Param("clientOrderId") long clientOrderId);

    int insertTradeIfAbsent(@Param("tradeId") String tradeId,
                            @Param("accountId") String accountId,
                            @Param("tradingDay") String tradingDay,
                            @Param("clientOrderId") long clientOrderId,
                            @Param("instrumentId") String instrumentId,
                            @Param("side") String side,
                            @Param("price") double price,
                            @Param("qty") int qty);

    Map<String, Object> findPositionState(@Param("accountId") String accountId,
                                          @Param("instrumentId") String instrumentId);

    int upsertPosition(@Param("accountId") String accountId,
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
}
