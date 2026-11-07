package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface PairConfigMapper {
    Map<String, Object> findPairConfig(@Param("strategyId") String strategyId);

    int upsertPairConfig(@Param("row") Map<String, Object> row);

    int updateStrategyLegs(@Param("strategyId") String strategyId,
                           @Param("leg1") String leg1,
                           @Param("leg2") String leg2);

    Map<String, Object> findOrs(@Param("orsId") String orsId);

    String findStrategyAccount(@Param("strategyId") String strategyId);

    Double findInstrumentTickSize(@Param("instrumentId") String instrumentId);
}
