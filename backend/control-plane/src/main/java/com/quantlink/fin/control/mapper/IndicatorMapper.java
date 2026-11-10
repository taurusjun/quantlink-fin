package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface IndicatorMapper {
    List<Map<String, Object>> listAll();

    List<Map<String, Object>> listEnabled();

    Map<String, Object> findById(@Param("id") String id);

    List<Map<String, Object>> history(@Param("id") String id, @Param("limit") int limit);

    int insert(@Param("row") Map<String, Object> row);

    int update(@Param("row") Map<String, Object> row);

    int insertValue(@Param("indicatorId") String indicatorId,
                    @Param("value") Double value,
                    @Param("status") String status,
                    @Param("message") String message);

    int archiveCurrent(@Param("id") String id, @Param("archivedBy") String archivedBy);

    int bumpVersion(@Param("id") String id);

    List<Map<String, Object>> listVersions(@Param("id") String id);

    Double latestFillLatency(@Param("strategyId") String strategyId);

    List<Double> dailyHistory(@Param("indicatorId") String indicatorId,
                              @Param("limit") int limit);

    int captureDaily(@Param("indicatorId") String indicatorId);
}
