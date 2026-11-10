package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyPnlMapper {
    List<String> listStrategyInstruments(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listStrategyTrades(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listPositions(@Param("accountId") String accountId,
                                            @Param("instrumentIds") List<String> instrumentIds);

    String findStrategyAccount(@Param("strategyId") String strategyId);

    List<String> listStrategyIds();

    int insertSnapshot(@Param("row") Map<String, Object> row);

    List<Map<String, Object>> history(@Param("strategyId") String strategyId,
                                      @Param("limit") int limit);
}
