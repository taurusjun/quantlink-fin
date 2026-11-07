package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface AgentStrategyBindingMapper {
    List<Map<String, Object>> list(@Param("agentId") String agentId);

    Integer countOrs(@Param("orsId") String orsId,
                     @Param("agentId") String agentId);

    String findBindingAgent(@Param("strategyId") String strategyId);

    int bind(@Param("agentId") String agentId,
             @Param("orsId") String orsId,
             @Param("strategyId") String strategyId,
             @Param("strategyVersion") String strategyVersion,
             @Param("processKey") String processKey);

    int unbind(@Param("agentId") String agentId,
               @Param("strategyId") String strategyId);
}
