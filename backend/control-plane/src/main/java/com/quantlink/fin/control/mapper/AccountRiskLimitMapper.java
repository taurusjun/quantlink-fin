package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface AccountRiskLimitMapper {
    Map<String, Object> find(@Param("accountId") String accountId);

    List<Map<String, Object>> listAll();

    int upsert(@Param("row") Map<String, Object> row);

    int countAccount(@Param("accountId") String accountId);
}
