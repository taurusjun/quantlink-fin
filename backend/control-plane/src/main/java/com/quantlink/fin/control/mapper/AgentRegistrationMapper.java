package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface AgentRegistrationMapper {
    int register(@Param("agentId") String agentId,
                 @Param("hostname") String hostname,
                 @Param("agentVersion") String agentVersion,
                 @Param("bootId") String bootId);

    int heartbeat(@Param("agentId") String agentId,
                  @Param("bootId") String bootId,
                  @Param("loadJson") String loadJson);

    int updateOrsStatus(@Param("status") String status,
                        @Param("pid") long pid,
                        @Param("error") String error,
                        @Param("startedAt") String startedAt,
                        @Param("loginStatus") String loginStatus,
                        @Param("loginAt") String loginAt,
                        @Param("orsId") String orsId,
                        @Param("agentId") String agentId);

    List<Map<String, Object>> listStrategyBindings(@Param("agentId") String agentId);
}
