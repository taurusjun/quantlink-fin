package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface RuntimeMapper {
    List<Map<String, Object>> listInstances();

    int markStaleInstancesDown();

    int markStaleAgentsOffline();

    int stopOrsForOfflineAgents();

    int upsertHotState(@Param("instanceId") String instanceId,
                       @Param("strategyId") String strategyId,
                       @Param("loadedVersion") String loadedVersion,
                       @Param("pendingVersion") String pendingVersion,
                       @Param("loadedConfigHash") String loadedConfigHash,
                       @Param("status") String status);

    int upsertInstance(@Param("instanceId") String instanceId,
                       @Param("strategyId") String strategyId,
                       @Param("actualVersion") String actualVersion,
                       @Param("versionHash") String versionHash,
                       @Param("status") String status,
                       @Param("pid") Integer pid);
}
