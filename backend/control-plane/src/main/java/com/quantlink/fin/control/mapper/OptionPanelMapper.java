package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Storage of the option panel snapshots published by the runtime. */
@Mapper
public interface OptionPanelMapper {
    /** Stores one chain snapshot, replacing the previous one. */
    int upsert(@Param("chainId") String chainId,
               @Param("underlyingId") String underlyingId,
               @Param("tradingDay") Integer tradingDay,
               @Param("expiryDate") String expiryDate,
               @Param("version") long version,
               @Param("publishedAt") Instant publishedAt,
               @Param("snapshot") String snapshot,
               @Param("contractCount") int contractCount);

    List<Map<String, Object>> listChains();

    Map<String, Object> findChain(@Param("chainId") String chainId);

    /** Stores a chain's quote-centre backup unless a newer one is already there. */
    int upsertCenterState(@Param("chainId") String chainId,
                          @Param("algorithm") String algorithm,
                          @Param("savedAt") Instant savedAt,
                          @Param("state") String state);

    /** The chain's quote-centre backup as the runtime sent it, null when there is none. */
    String findCenterState(@Param("chainId") String chainId);
}
