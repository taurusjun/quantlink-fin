package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface InstrumentMarginMapper {
    List<Map<String, Object>> listAll();

    List<Map<String, Object>> listByAccount(@Param("accountId") String accountId);

    int upsert(@Param("row") Map<String, Object> row);

    int countAccount(@Param("accountId") String accountId);

    int countInstrument(@Param("instrumentId") String instrumentId);

    Map<String, Object> find(@Param("accountId") String accountId,
                             @Param("instrumentId") String instrumentId,
                             @Param("hedgeFlag") String hedgeFlag);
}
