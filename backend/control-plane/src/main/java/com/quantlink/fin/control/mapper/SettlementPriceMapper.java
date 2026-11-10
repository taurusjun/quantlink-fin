package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface SettlementPriceMapper {
    int upsert(@Param("instrumentId") String instrumentId,
               @Param("tradingDay") String tradingDay,
               @Param("price") double price,
               @Param("source") String source);

    List<Map<String, Object>> findDay(@Param("tradingDay") String tradingDay);
}
