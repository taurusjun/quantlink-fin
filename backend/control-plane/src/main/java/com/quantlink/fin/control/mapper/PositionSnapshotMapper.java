package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PositionSnapshotMapper {
    int insertHistory(@Param("accountId") String accountId);

    java.time.Instant latestTradeAt(@Param("accountId") String accountId);

    int deletePositions(@Param("accountId") String accountId);

    int upsertPosition(@Param("accountId") String accountId,
                       @Param("instrumentId") String instrumentId,
                       @Param("longQty") int longQty,
                       @Param("shortQty") int shortQty,
                       @Param("todayLong") int todayLong,
                       @Param("todayShort") int todayShort,
                       @Param("yesterdayLong") int yesterdayLong,
                       @Param("yesterdayShort") int yesterdayShort,
                       @Param("avgPrice") double avgPrice);
}
