package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface RuntimeRiskReportMapper {
    Map<String, Object> findByStrategy(@Param("strategyId") String strategyId);

    Map<String, Object> findLatestByAccount(@Param("accountId") String accountId);

    int upsert(@Param("row") Map<String, Object> row);
}
