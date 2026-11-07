package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface InstrumentFeeMapper {
    List<Map<String, Object>> listAll();

    List<Map<String, Object>> listForStrategy(@Param("strategyId") String strategyId,
                                              @Param("accountId") String accountId);

    int upsert(@Param("row") Map<String, Object> row);

    int countInstrument(@Param("instrumentId") String instrumentId);

    int countAccount(@Param("accountId") String accountId);
}
