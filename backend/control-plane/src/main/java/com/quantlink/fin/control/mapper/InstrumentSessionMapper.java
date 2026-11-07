package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface InstrumentSessionMapper {
    List<Map<String, Object>> findSessions(@Param("instrumentId") String instrumentId);

    String findExchange(@Param("instrumentId") String instrumentId);
}
