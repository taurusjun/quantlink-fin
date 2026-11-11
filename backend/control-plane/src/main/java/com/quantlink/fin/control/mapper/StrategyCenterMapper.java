package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyCenterMapper {
    List<String> allowedAccountIds(@Param("username") String username);

    int userIsAdmin(@Param("username") String username);

    String permissionRole(@Param("username") String username,
                          @Param("accountId") String accountId);

    List<Map<String, Object>> listStrategies(@Param("accountIds") List<String> accountIds);

    /** Today's order counts for the trader KPI; scoped to the caller's accounts. */
    Map<String, Object> todayOrderStats(@Param("accountIds") List<String> accountIds);

    /** Unacknowledged P0 alerts seen in the last five minutes: the trader blocker. */
    Map<String, Object> recentBlockingAlerts(@Param("accountIds") List<String> accountIds);

    Map<String, Object> findStrategy(@Param("strategyId") String strategyId);

    Map<String, Object> findInstrument(@Param("instrumentId") String instrumentId);

    List<Map<String, Object>> listPositions(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listIndicators(@Param("strategyId") String strategyId);

    Map<String, Object> findPairConfig(@Param("strategyId") String strategyId);

    Map<String, Object> latestReconciliation(@Param("scopeType") String scopeType,
                                             @Param("scopeId") String scopeId);

    List<Map<String, Object>> listAudit(@Param("strategyId") String strategyId,
                                        @Param("limit") int limit);

    int openPositionQty(@Param("strategyId") String strategyId);

    List<Map<String, Object>> pageOrders(@Param("strategyId") String strategyId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    long countOrders(@Param("strategyId") String strategyId);

    long countOpenPositions(@Param("strategyId") String strategyId);

    long countActiveDeployments(@Param("strategyId") String strategyId);

    long countRunningDeployments(@Param("strategyId") String strategyId);

    int purgeStrategy(@Param("strategyId") String strategyId);

    List<Map<String, Object>> pageTrades(@Param("strategyId") String strategyId,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    long countTrades(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listVersions(@Param("strategyId") String strategyId);

    Map<String, Object> findVersion(@Param("strategyId") String strategyId,
                                    @Param("version") String version);

    List<Map<String, Object>> listDeployments(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listAccounts(@Param("accountIds") List<String> accountIds);

    Map<String, Object> findAccount(@Param("accountId") String accountId);

    List<Map<String, Object>> accountPositions(@Param("accountId") String accountId);

    Map<String, Object> latestAccountPnl(@Param("accountId") String accountId);

    List<Map<String, Object>> accountStrategies(@Param("accountId") String accountId);

    List<Map<String, Object>> listUnassigned(@Param("accountIds") List<String> accountIds);

    Map<String, Object> findUnassigned(@Param("tradeId") String tradeId);

    int claimUnassigned(@Param("tradeId") String tradeId,
                        @Param("bookId") String bookId,
                        @Param("strategyId") String strategyId,
                        @Param("claimedBy") String claimedBy);

    int reassignTrade(@Param("tradeId") String tradeId,
                      @Param("bookId") String bookId,
                      @Param("strategyId") String strategyId);

    int insertAssignment(@Param("tradeId") String tradeId,
                         @Param("bookId") String bookId,
                         @Param("qty") int qty,
                         @Param("reason") String reason,
                         @Param("approvedBy") String approvedBy);

    Map<String, Object> findBook(@Param("bookId") String bookId);

    List<Map<String, Object>> listBooks(@Param("accountIds") List<String> accountIds);

    List<Map<String, Object>> manualBookPositions(@Param("accountIds") List<String> accountIds);

    List<Map<String, Object>> manualBookOrders(@Param("accountIds") List<String> accountIds);

    List<Map<String, Object>> manualBookTrades(@Param("accountIds") List<String> accountIds);

    Map<String, Object> findOrderWithBook(@Param("clientOrderId") long clientOrderId);

    int insertBookForAccount(@Param("bookId") String bookId,
                             @Param("bookType") String bookType,
                             @Param("accountId") String accountId,
                             @Param("displayName") String displayName);

    int insertStrategyBook(@Param("strategyId") String strategyId);

    int bindStrategyBook(@Param("strategyId") String strategyId,
                         @Param("accountId") String accountId,
                         @Param("counterpartyId") String counterpartyId);

    int forkStrategy(@Param("sourceId") String sourceId,
                     @Param("newId") String newId,
                     @Param("name") String name,
                     @Param("version") String version);

    int insertVersion(@Param("strategyId") String strategyId,
                      @Param("version") String version,
                      @Param("configJson") String configJson,
                      @Param("parentVersion") String parentVersion,
                      @Param("createdBy") String createdBy,
                      @Param("changeNote") String changeNote);

    int setCurrentVersion(@Param("strategyId") String strategyId,
                          @Param("version") String version);

    String indicatorOwner(@Param("id") String id);

    List<Map<String, Object>> indicatorOwners(@Param("ids") List<String> ids);

    int insertIndicatorFork(@Param("copyId") String copyId,
                            @Param("newStrategyId") String newStrategyId,
                            @Param("sourceIndicatorId") String sourceIndicatorId);

    int insertIndicatorForks(@Param("newStrategyId") String newStrategyId,
                             @Param("rows") List<Map<String, String>> rows);

    int updateStrategyConfig(@Param("strategyId") String strategyId,
                             @Param("configJson") String configJson);


    int copyPairConfigForFork(@Param("sourceId") String sourceId,
                              @Param("newId") String newId);

}
