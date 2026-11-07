package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface CommonConfigMapper {
    Map<String, Object> findGlobal();

    Map<String, Object> findOverride(@Param("strategyId") String strategyId);

    int countOverride(@Param("strategyId") String strategyId);

    int upsertOverride(@Param("row") Map<String, Object> row);

    int upsertGlobal(@Param("row") Map<String, Object> row);

    int deleteOverride(@Param("strategyId") String strategyId);
}
