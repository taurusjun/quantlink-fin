package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface CloseSnapshotMapper {
    Map<String, Object> findRunByKey(@Param("tradingDay") LocalDate tradingDay,
                                     @Param("sessionType") String sessionType,
                                     @Param("runKey") String runKey);

    int insertRun(@Param("runId") String runId,
                  @Param("tradingDay") LocalDate tradingDay,
                  @Param("sessionType") String sessionType,
                  @Param("runKey") String runKey,
                  @Param("status") String status,
                  @Param("cutoffAt") Instant cutoffAt,
                  @Param("source") String source);

    int finishRun(@Param("runId") String runId,
                  @Param("status") String status,
                  @Param("issueCount") int issueCount,
                  @Param("issuesJson") String issuesJson);

    List<String> listTradingAccounts();

    Instant latestPositionSnapshotAt();

    Instant latestRunCutoff();

    List<Map<String, Object>> listAccountPositions();

    List<Map<String, Object>> listStrategyPositions();

    List<Map<String, Object>> listManualPositions();

    List<Map<String, Object>> listDailyStates();

    List<Map<String, Object>> listActiveDeployments();

    List<Map<String, Object>> listStrategyVersions();

    List<Map<String, Object>> listPairStrategies();

    int insertSnapshot(@Param("row") Map<String, Object> row);

    int insertItem(@Param("snapshotId") String snapshotId,
                   @Param("row") Map<String, Object> row);

    int insertDailyInit(@Param("row") Map<String, Object> row);

    int closeOpenBaselines(@Param("scopeType") String scopeType,
                           @Param("scopeId") String scopeId,
                           @Param("effectiveUntil") Instant effectiveUntil);

    int insertBaseline(@Param("row") Map<String, Object> row);

    List<Map<String, Object>> listSnapshots(@Param("runId") String runId);

    List<Map<String, Object>> listItems(@Param("snapshotId") String snapshotId);

    List<Map<String, Object>> listItemsForRun(@Param("runId") String runId);

    List<Map<String, Object>> listDailyInit(@Param("runId") String runId);

    Map<String, Object> findRun(@Param("runId") String runId);

    List<Map<String, Object>> listRuns(@Param("limit") int limit);

    Map<String, Object> findLatestBaseline(@Param("scopeType") String scopeType,
                                           @Param("scopeId") String scopeId,
                                           @Param("instrumentId") String instrumentId);

    Instant maxBaselineAsOf(@Param("scopeType") String scopeType,
                            @Param("scopeId") String scopeId);
}
