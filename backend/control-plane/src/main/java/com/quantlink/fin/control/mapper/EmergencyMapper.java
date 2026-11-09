package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface EmergencyMapper {
    List<Map<String, Object>> listSystemState();

    int upsertState(@Param("key") String key,
                    @Param("value") String value);

    int pauseActiveStrategies();

    int requestStopActiveInstances();

    int pauseActiveDeployments();

    List<Map<String, Object>> listCancelableOrders(@Param("scopeType") String scopeType,
                                                   @Param("scopeValue") String scopeValue);

    int updateOrderStatus(@Param("status") String status,
                          @Param("clientOrderId") long clientOrderId);

    List<Map<String, Object>> listCancelableOrdersByStrategy(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listOpenOffsetOrders(@Param("accountId") String accountId,
                                                   @Param("instrumentId") String instrumentId);

    String findStrategyOrs(@Param("strategyId") String strategyId);

    List<String> listActiveStrategyIds();

    List<String> listStrategyIdsByAccount(@Param("accountId") String accountId);

    List<String> listAllStrategyIds();

    String findStrategyAccount(@Param("strategyId") String strategyId);

    int pauseStrategy(@Param("strategyId") String strategyId);

    int pauseDeploymentsByStrategy(@Param("strategyId") String strategyId);

    int pauseStrategiesForAccount(@Param("accountId") String accountId);

    int pauseDeploymentsForAccount(@Param("accountId") String accountId);
}
