package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface ShadowOrderMapper {
    int insert(@Param("strategyId") String strategyId,
               @Param("instrumentId") String instrumentId,
               @Param("side") String side,
               @Param("price") double price,
               @Param("qty") int qty,
               @Param("signal") String signal);

    List<Map<String, Object>> recent(@Param("limit") int limit);
}
