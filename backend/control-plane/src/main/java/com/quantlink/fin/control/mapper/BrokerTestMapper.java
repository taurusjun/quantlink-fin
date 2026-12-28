package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** Broker acceptance test: count rules, their warnings and the duplicate orders held back. */
@Mapper
public interface BrokerTestMapper {
    /** Every rule with the account's count in its window and the id of its open warning, if any. */
    List<Map<String, Object>> rules(@Param("accountId") String accountId);

    int updateRule(@Param("metric") String metric,
                   @Param("threshold") int threshold,
                   @Param("windowSeconds") int windowSeconds,
                   @Param("enabled") boolean enabled);

    int openAlert(@Param("accountId") String accountId,
                  @Param("metric") String metric,
                  @Param("threshold") int threshold,
                  @Param("windowSeconds") int windowSeconds,
                  @Param("count") int count);

    int raisePeak(@Param("id") long id, @Param("count") int count);

    int resolveAlert(@Param("id") long id);

    /** Newest first, for the test report. */
    List<Map<String, Object>> alerts(@Param("accountId") String accountId, @Param("limit") int limit);

    int insertDuplicate(@Param("accountId") String accountId,
                        @Param("strategyId") String strategyId,
                        @Param("instrumentId") String instrumentId,
                        @Param("side") String side,
                        @Param("price") double price,
                        @Param("clientOrderId") long clientOrderId);
}
