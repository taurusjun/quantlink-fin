package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyDailyStateMapper {
    Map<String, Object> find(@Param("strategyId") String strategyId,
                             @Param("version") String version,
                             @Param("deploymentId") Long deploymentId);

    Map<String, Object> findDeployment(@Param("strategyId") String strategyId);

    int upsert(@Param("row") Map<String, Object> row);

    List<Map<String, Object>> listPairSnapshots();

    Map<String, Object> findPairSnapshot(@Param("strategyId") String strategyId);

    Map<String, Object> findNetPosition(@Param("accountId") String accountId,
                                        @Param("instrumentId") String instrumentId);
}
