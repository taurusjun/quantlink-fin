package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface TradingSessionOverrideMapper {
    List<Map<String, Object>> list(@Param("instrumentId") String instrumentId,
                                   @Param("from") LocalDate from,
                                   @Param("to") LocalDate to);

    Map<String, Object> find(@Param("instrumentId") String instrumentId,
                             @Param("tradeDate") LocalDate tradeDate,
                             @Param("sessionType") String sessionType);

    int upsert(@Param("instrumentId") String instrumentId,
               @Param("tradeDate") LocalDate tradeDate,
               @Param("sessionType") String sessionType,
               @Param("enabled") boolean enabled,
               @Param("startTime") String startTime,
               @Param("endTime") String endTime,
               @Param("reason") String reason,
               @Param("updatedBy") String updatedBy);

    int delete(@Param("instrumentId") String instrumentId,
               @Param("tradeDate") LocalDate tradeDate,
               @Param("sessionType") String sessionType);
}
