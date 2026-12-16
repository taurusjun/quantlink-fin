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
}
