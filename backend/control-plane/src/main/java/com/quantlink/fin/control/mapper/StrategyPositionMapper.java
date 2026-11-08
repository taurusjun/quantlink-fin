package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyPositionMapper {
    Map<String, Object> find(@Param("strategyId") String strategyId,
                             @Param("accountId") String accountId,
                             @Param("instrumentId") String instrumentId);

    int upsert(@Param("row") Map<String, Object> row);

    List<Map<String, Object>> listByStrategy(@Param("strategyId") String strategyId);

    List<String> listStrategyIds();

    List<String> listStrategyIdsForScheduler();
}
