package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface RiskThresholdMapper {
    List<Map<String, Object>> list();

    Map<String, Object> find(@Param("metric") String metric);

    int update(@Param("metric") String metric,
               @Param("threshold") int threshold,
               @Param("windowSeconds") int windowSeconds,
               @Param("enabled") boolean enabled);

    int insertEvent(@Param("metric") String metric,
                    @Param("strategyId") String strategyId,
                    @Param("instrumentId") String instrumentId,
                    @Param("side") String side,
                    @Param("price") double price,
                    @Param("clientOrderId") Long clientOrderId);

    int countEvents(@Param("metric") String metric,
                    @Param("windowSeconds") int windowSeconds);

    int countOrders(@Param("windowSeconds") int windowSeconds);

    int countCancels(@Param("windowSeconds") int windowSeconds);

    int countTrades(@Param("windowSeconds") int windowSeconds);
}
