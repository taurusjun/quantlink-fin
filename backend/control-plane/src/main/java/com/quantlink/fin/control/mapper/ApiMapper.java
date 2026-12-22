package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

@Mapper
public interface ApiMapper {
    Map<String, Object> findActiveUser(@Param("username") String username);

    Map<String, Object> findPreferences(@Param("username") String username);

    int updatePreferences(@Param("username") String username,
                          @Param("preferredOrsId") String preferredOrsId,
                          @Param("preferredAccountId") String preferredAccountId);

    List<Map<String, Object>> listInstruments();

    List<Map<String, Object>> listInstrumentSessions();

    List<Map<String, Object>> listAccounts();

    List<Map<String, Object>> listPositions();

    List<Map<String, Object>> listPositionLedger();

    List<Map<String, Object>> listOrders();

    Map<String, Object> orderCounts(@Param("startTs") Timestamp startTs,
                                    @Param("endTs") Timestamp endTs,
                                    @Param("accountId") String accountId,
                                    @Param("strategyId") String strategyId);

    long countOrders(@Param("status") String status,
                     @Param("startTs") Timestamp startTs,
                     @Param("endTs") Timestamp endTs,
                     @Param("accountId") String accountId,
                     @Param("strategyId") String strategyId);

    List<Map<String, Object>> pageOrders(@Param("status") String status,
                                         @Param("startTs") Timestamp startTs,
                                         @Param("endTs") Timestamp endTs,
                                         @Param("accountId") String accountId,
                                         @Param("strategyId") String strategyId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    long countTrades(@Param("startTs") Timestamp startTs,
                     @Param("endTs") Timestamp endTs,
                     @Param("accountId") String accountId,
                     @Param("strategyId") String strategyId,
                     @Param("clientOrderId") Long clientOrderId);

    List<Map<String, Object>> pageTrades(@Param("startTs") Timestamp startTs,
                                         @Param("endTs") Timestamp endTs,
                                         @Param("accountId") String accountId,
                                         @Param("strategyId") String strategyId,
                                         @Param("clientOrderId") Long clientOrderId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    /** Fills of a chain's futures and options since {@code startTs}, newest first. */
    List<Map<String, Object>> sessionTrades(@Param("startTs") Timestamp startTs,
                                            @Param("strategyId") String strategyId,
                                            @Param("chain") String chain,
                                            @Param("limit") int limit);

    List<Map<String, Object>> listStrategies();

    List<Map<String, Object>> recentAudit();
}
