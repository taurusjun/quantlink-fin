package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface BookPositionMapper {
    Map<String, Object> find(@Param("bookId") String bookId,
                             @Param("accountId") String accountId,
                             @Param("exchange") String exchange,
                             @Param("instrumentId") String instrumentId);

    int upsert(@Param("row") Map<String, Object> row);

    int rollover(@Param("accountId") String accountId);
}
