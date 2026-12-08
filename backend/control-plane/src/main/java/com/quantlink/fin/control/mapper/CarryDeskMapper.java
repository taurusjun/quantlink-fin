package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** Storage of the volatility desk: runner snapshots, drafts, IV samples and bands. */
@Mapper
public interface CarryDeskMapper {
    int upsertState(@Param("strategyId") String strategyId,
                    @Param("orsId") String orsId,
                    @Param("version") String version,
                    @Param("stateJson") String stateJson);

    List<Map<String, Object>> findState(@Param("strategyId") String strategyId);

    List<Map<String, Object>> listStates();

    int upsertDraft(@Param("strategyId") String strategyId,
                    @Param("expiry") int expiry,
                    @Param("draftJson") String draftJson,
                    @Param("draftHash") String draftHash,
                    @Param("updatedBy") String updatedBy);

    int deleteDraft(@Param("strategyId") String strategyId,
                    @Param("expiry") int expiry);

    List<Map<String, Object>> listDrafts(@Param("strategyId") String strategyId);

    int upsertSample(@Param("strategyId") String strategyId,
                     @Param("expiry") int expiry,
                     @Param("tradeDate") String tradeDate,
                     @Param("product") String product,
                     @Param("atmVol") double atmVol,
                     @Param("skew") double skew);

    List<Map<String, Object>> listSampleMeans();

    int upsertBand(@Param("product") String product,
                   @Param("expiry") int expiry,
                   @Param("asOf") String asOf,
                   @Param("halfWidthVolPt") double halfWidthVolPt,
                   @Param("wingHalfWidthVolPt") double wingHalfWidthVolPt,
                   @Param("lowVol") double lowVol,
                   @Param("highVol") double highVol,
                   @Param("sampleDays") int sampleDays);

    List<Map<String, Object>> listBands();

    /** Recent orders of the strategy and of the account's manual book on the expiry's contracts. */
    List<Map<String, Object>> deskOrders(@Param("strategyId") String strategyId,
                                         @Param("accountId") String accountId,
                                         @Param("instrumentIds") List<String> instrumentIds,
                                         @Param("limit") int limit);

    List<Map<String, Object>> deskTrades(@Param("accountId") String accountId,
                                         @Param("instrumentIds") List<String> instrumentIds,
                                         @Param("limit") int limit);
}
