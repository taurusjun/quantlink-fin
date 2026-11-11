package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyAlertMapper {
    List<Map<String, Object>> list(@Param("status") String status,
                                   @Param("today") boolean today,
                                   @Param("limit") int limit);

    int purgeOld();

    Map<String, Object> findOrs(@Param("orsId") String orsId);

    Map<String, Object> findAlert(@Param("alertId") long alertId);

    Map<String, Object> findLatest(@Param("strategyId") String strategyId,
                                   @Param("instrumentId") String instrumentId,
                                   @Param("side") String side,
                                   @Param("reasonKey") String reasonKey);

    Boolean ackedWithin30Minutes(@Param("ackedAt") Object ackedAt);

    long bumpAlert(@Param("alertId") long alertId,
                   @Param("price") double price,
                   @Param("qty") int qty,
                   @Param("reason") String reason);

    Long insertAlert(@Param("strategyId") String strategyId,
                     @Param("orsId") String orsId,
                     @Param("accountId") String accountId,
                     @Param("instrumentId") String instrumentId,
                     @Param("side") String side,
                     @Param("price") double price,
                     @Param("qty") int qty,
                     @Param("reason") String reason,
                     @Param("reasonCode") String reasonCode,
                     @Param("fingerprint") String fingerprint,
                     @Param("severity") String severity,
                     @Param("requestId") String requestId);

    int ackAlert(@Param("alertId") long alertId,
                 @Param("ackedBy") String ackedBy);

    int silenceAlert(@Param("alertId") long alertId,
                     @Param("minutes") int minutes,
                     @Param("silencedBy") String silencedBy);

    int unsilenceAlert(@Param("alertId") long alertId);
}
