package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface TradingMapper {
    List<Map<String, Object>> listDeployments();

    Long insertDeployment(@Param("strategyId") String strategyId,
                          @Param("version") String version,
                          @Param("target") String target,
                          @Param("mode") String mode,
                          @Param("status") String status);

    Map<String, Object> findStrategy(@Param("id") String id);

    int insertStrategy(@Param("name") String name,
                       @Param("strategyType") String strategyType,
                       @Param("status") String status,
                       @Param("version") String version,
                       @Param("configJson") String configJson);

    int updateStrategy(@Param("id") String id,
                       @Param("name") String name,
                       @Param("strategyType") String strategyType,
                       @Param("status") String status,
                       @Param("version") String version,
                       @Param("configJson") String configJson);

    int updateStrategyStatus(@Param("id") String id,
                             @Param("status") String status);

    List<Map<String, Object>> findVenue(@Param("venue") String venue);

    String findVenueByType(@Param("venueType") String venueType);

    String findAccountVenue(@Param("accountId") String accountId);

    Long nextClientOrderId();

    Map<String, Object> findOrderByRequestId(@Param("requestId") String requestId);

    int insertManualOrder(@Param("clientOrderId") Long clientOrderId,
                          @Param("accountId") String accountId,
                          @Param("instrumentId") String instrumentId,
                          @Param("side") String side,
                          @Param("offsetFlag") String offsetFlag,
                          @Param("price") double price,
                          @Param("qty") int qty,
                          @Param("venue") String venue,
                          @Param("requestId") String requestId,
                          @Param("timeInForce") String timeInForce,
                          @Param("orderType") String orderType,
                          @Param("reduceOnly") boolean reduceOnly,
                          @Param("tradingDay") String tradingDay);

    int updateOrderFill(@Param("clientOrderId") Long clientOrderId,
                        @Param("status") String status,
                        @Param("filledQty") int filledQty);

    int insertTrade(@Param("tradeId") String tradeId,
                    @Param("accountId") String accountId,
                    @Param("tradingDay") String tradingDay,
                    @Param("clientOrderId") Long clientOrderId,
                    @Param("instrumentId") String instrumentId,
                    @Param("side") String side,
                    @Param("price") double price,
                    @Param("qty") int qty);

    List<Map<String, Object>> findPositionState(@Param("accountId") String accountId,
                                                @Param("instrumentId") String instrumentId);

    List<Map<String, Object>> findPositionLedgerState(@Param("accountId") String accountId,
                                                      @Param("instrumentId") String instrumentId);

    int upsertPosition(@Param("accountId") String accountId,
                       @Param("instrumentId") String instrumentId,
                       @Param("longQty") int longQty,
                       @Param("shortQty") int shortQty,
                       @Param("todayLong") int todayLong,
                       @Param("todayShort") int todayShort,
                       @Param("yesterdayLong") int yesterdayLong,
                       @Param("yesterdayShort") int yesterdayShort,
                       @Param("avgPrice") double avgPrice);

    List<Map<String, Object>> findInstrument(@Param("instrumentId") String instrumentId);

    List<Map<String, Object>> findAccount(@Param("accountId") String accountId);

    String findSystemState(@Param("key") String key);
}
