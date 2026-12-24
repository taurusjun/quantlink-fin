package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * Per-contract controls of a strategy (docs/architecture/33 §3): the controls in
 * force, their history, and the strategy's receipts. Stores what the trader and
 * the strategy sent; derives nothing.
 */
@Mapper
public interface LegControlMapper {
    int recordFill(@Param("strategyId") String strategyId, @Param("accountId") String accountId,
                   @Param("clientOrderId") long clientOrderId, @Param("tradeId") String tradeId,
                   @Param("iv") double iv);
    List<Map<String, Object>> deskOrders(@Param("strategyId") String strategyId);

    /** Takes the strategy's next revision; the row lock serializes concurrent changes. */
    long nextRevision(@Param("strategyId") String strategyId);

    Map<String, Object> findState(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listControls(@Param("strategyId") String strategyId);

    Map<String, Object> findControl(@Param("strategyId") String strategyId,
                                    @Param("instrumentId") String instrumentId);

    int upsertControl(@Param("strategyId") String strategyId,
                      @Param("instrumentId") String instrumentId,
                      @Param("mode") String mode,
                      @Param("maxLots") Integer maxLots,
                      @Param("lotQty") Integer lotQty,
                      @Param("thetaMult") double thetaMult,
                      @Param("revision") long revision,
                      @Param("reason") String reason,
                      @Param("operator") String operator);

    int insertHistory(@Param("strategyId") String strategyId,
                      @Param("revision") long revision,
                      @Param("instrumentId") String instrumentId,
                      @Param("beforeValue") String beforeValue,
                      @Param("afterValue") String afterValue,
                      @Param("reason") String reason,
                      @Param("operator") String operator,
                      @Param("requestId") String requestId);

    /** Newest first; {@code instrumentId} null for every contract. */
    List<Map<String, Object>> history(@Param("strategyId") String strategyId,
                                      @Param("instrumentId") String instrumentId,
                                      @Param("limit") int limit);

    /** Stores the strategy's receipt and its per-contract status as sent. */
    int report(@Param("strategyId") String strategyId,
               @Param("fetchedRevision") long fetchedRevision,
               @Param("appliedRevision") long appliedRevision,
               @Param("orsId") String orsId,
               @Param("chains") String chains,
               @Param("legs") String legs,
               @Param("pnl") String pnl);

    int markReceived(@Param("strategyId") String strategyId, @Param("revision") long revision);

    int markApplied(@Param("strategyId") String strategyId, @Param("revision") long revision);

    int markRejected(@Param("strategyId") String strategyId,
                     @Param("revision") long revision,
                     @Param("instrumentId") String instrumentId,
                     @Param("reason") String reason);

    /** Changes neither applied nor rejected after {@code seconds}, not alerted yet. */
    List<Map<String, Object>> overdue(@Param("seconds") int seconds);

    int markTimeout(@Param("id") long id);

    /** Strategies whose last receipt names {@code chain}. */
    List<Map<String, Object>> statesOfChain(@Param("chain") String chain);
}
