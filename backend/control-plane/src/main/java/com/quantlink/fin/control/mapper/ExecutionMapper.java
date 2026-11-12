package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface ExecutionMapper {
    List<Map<String, Object>> listAgents();

    List<Map<String, Object>> listOrsInstances();

    List<Map<String, Object>> listStrategyBindings();

    List<Map<String, Object>> listRuntimeInstances();

    List<Map<String, Object>> listDeployments();

    Integer countDuplicateActiveAccounts();

    Integer countDuplicateActiveAgents();

    Integer countDuplicateActiveOrderStreams();

    Map<String, Object> findOrs(@Param("orsId") String orsId);

    String findAccountVenue(@Param("accountId") String accountId);

    int countActiveStreamConflicts(@Param("excludeOrsId") String excludeOrsId,
                                   @Param("orderChannel") String orderChannel,
                                   @Param("orderStream") int orderStream,
                                   @Param("cancelChannel") String cancelChannel,
                                   @Param("cancelStream") int cancelStream,
                                   @Param("updateChannel") String updateChannel,
                                   @Param("updateStream") int updateStream,
                                   @Param("tradeChannel") String tradeChannel,
                                   @Param("tradeStream") int tradeStream,
                                   @Param("positionChannel") String positionChannel,
                                   @Param("positionStream") int positionStream);

    int upsertOrs(@Param("orsId") String orsId,
                  @Param("agentId") String agentId,
                  @Param("venueId") String venueId,
                  @Param("accountId") String accountId,
                  @Param("adapterKind") String adapterKind,
                  @Param("processKey") String processKey,
                  @Param("status") String status,
                  @Param("fencingToken") long fencingToken,
                  @Param("orderChannel") String orderChannel,
                  @Param("orderStream") int orderStream,
                  @Param("cancelChannel") String cancelChannel,
                  @Param("cancelStream") int cancelStream,
                  @Param("updateChannel") String updateChannel,
                  @Param("updateStream") int updateStream,
                  @Param("tradeChannel") String tradeChannel,
                  @Param("tradeStream") int tradeStream,
                  @Param("mdChannel") String mdChannel,
                  @Param("mdStream") int mdStream,
                  @Param("positionChannel") String positionChannel,
                  @Param("positionStream") int positionStream);

    int insertPositionHistory(@Param("accountId") String accountId,
                              @Param("orsId") String orsId);

    int deletePositions(@Param("accountId") String accountId);

    int upsertPosition(@Param("accountId") String accountId,
                       @Param("instrumentId") String instrumentId,
                       @Param("longQty") int longQty,
                       @Param("shortQty") int shortQty,
                       @Param("todayLong") int todayLong,
                       @Param("todayShort") int todayShort,
                       @Param("yesterdayLong") int yesterdayLong,
                       @Param("yesterdayShort") int yesterdayShort,
                       @Param("avgPrice") double avgPrice);

    List<Map<String, Object>> listContexts();

    List<Map<String, Object>> listAgentSummaries();
}
