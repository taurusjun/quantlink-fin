package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface ReconciliationMapper {
    List<Map<String, Object>> listPositionNets();

    Integer sumTradeNet(@Param("instrumentId") String instrumentId);

    List<Map<String, Object>> listFilledWithoutTrade();

    List<Map<String, Object>> listOrders();

    List<Map<String, Object>> listTrades();

    List<Map<String, Object>> listAccounts();

    List<Map<String, Object>> listPositions();

    List<Map<String, Object>> listStrategyPositionNets(@Param("strategyId") String strategyId);

    Integer sumStrategyTradeNet(@Param("strategyId") String strategyId,
                                @Param("instrumentId") String instrumentId);

    List<Map<String, Object>> listStrategyFilledWithoutTrade(@Param("strategyId") String strategyId);
}
