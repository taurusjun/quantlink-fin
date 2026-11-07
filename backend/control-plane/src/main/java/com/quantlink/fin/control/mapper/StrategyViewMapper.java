package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyViewMapper {
    Map<String, Object> findStrategy(@Param("id") String id);

    List<Map<String, Object>> listIndicators(@Param("strategyId") String strategyId);

    List<Map<String, Object>> pageOrders(@Param("strategyId") String strategyId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    List<Map<String, Object>> pageTrades(@Param("strategyId") String strategyId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    List<Map<String, Object>> latestShadowOrders(@Param("strategyId") String strategyId);

    List<Map<String, Object>> findPairState(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listTradesForStats(@Param("strategyId") String strategyId);

    Map<String, Object> statsCounts(@Param("strategyId") String strategyId);
}
