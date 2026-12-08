package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface InstrumentSessionMapper {
    List<Map<String, Object>> findSessions(@Param("instrumentId") String instrumentId);

    String findExchange(@Param("instrumentId") String instrumentId);

    /** The exchange of any listed contract of {@code product}, for a contract not listed itself. */
    String findExchangeByProduct(@Param("product") String product);

    int deleteForInstrument(@Param("instrumentId") String instrumentId);

    int insertSession(@Param("instrumentId") String instrumentId,
                      @Param("sessionType") String sessionType,
                      @Param("startTime") String startTime,
                      @Param("endTime") String endTime);
}
