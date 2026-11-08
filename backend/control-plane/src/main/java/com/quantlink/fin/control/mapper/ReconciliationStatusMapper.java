package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface ReconciliationStatusMapper {
    Map<String, Object> find(@Param("scopeType") String scopeType,
                             @Param("scopeId") String scopeId);

    List<String> listStrategyIds();

    List<Map<String, Object>> listAll();

    int insertRun(@Param("scopeType") String scopeType,
                  @Param("scopeId") String scopeId,
                  @Param("passed") boolean passed,
                  @Param("issueCount") int issueCount,
                  @Param("issuesJson") String issuesJson);

    int upsert(@Param("scopeType") String scopeType,
               @Param("scopeId") String scopeId,
               @Param("passed") boolean passed,
               @Param("issueCount") int issueCount,
               @Param("issuesJson") String issuesJson);
}
