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

    Integer countBindings(@Param("agentId") String agentId,
                          @Param("orsId") String orsId,
                          @Param("strategyId") String strategyId);

    List<Map<String, Object>> findExisting(@Param("strategyId") String strategyId,
                                           @Param("accountId") String accountId);

    Long insert(@Param("strategyId") String strategyId,
                @Param("strategyVersion") String strategyVersion,
                @Param("agentId") String agentId,
                @Param("accountId") String accountId,
                @Param("requestedBy") String requestedBy,
                @Param("orsId") String orsId);

    int updateExisting(@Param("strategyVersion") String strategyVersion,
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

    int pauseStrategyIfNoActiveDeployments(@Param("deploymentId") long deploymentId);

    int ack(@Param("actualState") String actualState,
            @Param("forcedStatus") String forcedStatus,
            @Param("error") String error,
            @Param("deploymentId") long deploymentId,
            @Param("generation") Long generation);
}
