package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyDeploymentMapper {
    List<Map<String, Object>> list();

    List<Map<String, Object>> forAgent(@Param("agentId") String agentId);

    List<Map<String, Object>> findState(@Param("strategyId") String strategyId,
                                        @Param("orsId") String orsId);

    Map<String, Object> findRunningOrs(@Param("orsId") String orsId);

    int bindStrategy(@Param("strategyId") String strategyId,
                     @Param("agentId") String agentId,
                     @Param("counterpartyId") String counterpartyId,
                     @Param("accountId") String accountId,
                     @Param("orsId") String orsId,
                     @Param("version") String version);

    int updateDeploymentStatus(@Param("strategyId") String strategyId,
                               @Param("status") String status);

    int updateDeploymentStatusByDeployment(@Param("deploymentId") long deploymentId,
                                           @Param("status") String status);

    Integer countBindings(@Param("agentId") String agentId,
                          @Param("orsId") String orsId,
                          @Param("strategyId") String strategyId);

    List<Map<String, Object>> findExisting(@Param("strategyId") String strategyId,
                                           @Param("accountId") String accountId);

    String strategyConfig(@Param("strategyId") String strategyId);

    Long insert(@Param("strategyId") String strategyId,
                @Param("strategyVersion") String strategyVersion,
                @Param("configHash") String configHash,
                @Param("agentId") String agentId,
                @Param("accountId") String accountId,
                @Param("requestedBy") String requestedBy,
                @Param("orsId") String orsId);

    int updateExisting(@Param("strategyVersion") String strategyVersion,
                       @Param("configHash") String configHash,
                       @Param("agentId") String agentId,
                       @Param("orsId") String orsId,
                       @Param("accountId") String accountId,
                       @Param("generation") long generation,
                       @Param("requestedBy") String requestedBy,
                       @Param("deploymentId") long deploymentId);

    int activate(@Param("deploymentId") long deploymentId,
                 @Param("requestedBy") String requestedBy);

    int markStrategyActive(@Param("deploymentId") long deploymentId);

    int deactivate(@Param("deploymentId") long deploymentId,
                   @Param("requestedBy") String requestedBy);

    int stop(@Param("deploymentId") long deploymentId,
             @Param("requestedBy") String requestedBy);

    int pauseStrategyIfNoActiveDeployments(@Param("deploymentId") long deploymentId);

    int insertHistory(@Param("deploymentId") long deploymentId,
                      @Param("strategyVersion") String strategyVersion,
                      @Param("configHash") String configHash,
                      @Param("generation") long generation,
                      @Param("requestedBy") String requestedBy);

    List<Map<String, Object>> listHistory(@Param("deploymentId") long deploymentId);

    Map<String, Object> latestHistory(@Param("deploymentId") long deploymentId);

    int setCurrentVersion(@Param("strategyId") String strategyId,
                          @Param("version") String version);

    /** Re-points every deployment of the strategy at a new version without a new generation (hot reload). */
    int retargetVersion(@Param("strategyId") String strategyId,
                        @Param("version") String version,
                        @Param("configHash") String configHash);

    int rollback(@Param("deploymentId") long deploymentId,
                 @Param("strategyVersion") String strategyVersion,
                 @Param("configHash") String configHash,
                 @Param("generation") long generation,
                 @Param("requestedBy") String requestedBy);

    List<Map<String, Object>> staleActive(@Param("ageSeconds") int ageSeconds);

    int markFailed(@Param("deploymentId") long deploymentId,
                   @Param("error") String error);

    int ack(@Param("actualState") String actualState,
            @Param("forcedStatus") String forcedStatus,
            @Param("error") String error,
            @Param("deploymentId") long deploymentId,
            @Param("generation") Long generation);
}
