package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PositionSnapshotMapper {
    Double findMultiplier(@Param("instrumentId") String instrumentId);

    int insertHistory(@Param("accountId") String accountId);

    java.time.Instant latestTradeAt(@Param("accountId") String accountId);

    int deletePositions(@Param("accountId") String accountId);

    int deletePositionsMissing(@Param("accountId") String accountId,
                               @Param("instrumentIds") java.util.List<String> instrumentIds);

    int upsertPosition(@Param("accountId") String accountId,
                       @Param("instrumentId") String instrumentId,
                       @Param("longQty") int longQty,
                       @Param("shortQty") int shortQty,
                       @Param("todayLong") int todayLong,
                       @Param("todayShort") int todayShort,
                       @Param("yesterdayLong") int yesterdayLong,
                       @Param("yesterdayShort") int yesterdayShort,
                       @Param("avgPrice") double avgPrice,
                       @Param("longAvgPrice") double longAvgPrice,
                       @Param("shortAvgPrice") double shortAvgPrice);
}
