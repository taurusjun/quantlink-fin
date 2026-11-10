package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyPositionMapper {
    int ensureStrategyBook(@Param("strategyId") String strategyId);

    Map<String, Object> findContext(@Param("strategyId") String strategyId,
                                    @Param("accountId") String accountId,
                                    @Param("instrumentId") String instrumentId);

    Map<String, Object> find(@Param("strategyId") String strategyId,
                             @Param("accountId") String accountId,
                             @Param("exchange") String exchange,
                             @Param("instrumentId") String instrumentId,
                             @Param("positionEpoch") long positionEpoch);

    Map<String, Object> findForUpdate(@Param("strategyId") String strategyId,
                                      @Param("accountId") String accountId,
                                      @Param("exchange") String exchange,
                                      @Param("instrumentId") String instrumentId,
                                      @Param("positionEpoch") long positionEpoch);

    int upsert(@Param("row") Map<String, Object> row);

    Map<String, Object> findAccountPosition(@Param("accountId") String accountId,
                                            @Param("instrumentId") String instrumentId);

    List<Map<String, Object>> listByStrategy(@Param("strategyId") String strategyId);

    int rollover(@Param("accountId") String accountId);

    List<String> listStrategyIds();

    List<String> listStrategyIdsForScheduler();
}
