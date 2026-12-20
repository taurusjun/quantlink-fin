package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Manual adjustments of a chain's quote centre (docs/architecture/33 §5): one row per
 * version, and the centre service's receipts. Stores what the trader and the centre
 * service sent; derives nothing.
 */
@Mapper
public interface CentreAdjustmentMapper {
    /** The chain's latest revision, or null when it was never adjusted. */
    Map<String, Object> latest(@Param("chainId") String chainId);

    /** The latest revision of each listed chain that has one; one query for every chain. */
    List<Map<String, Object>> latestOfChains(@Param("chainIds") List<String> chainIds);

    /** Newest first. */
    List<Map<String, Object>> history(@Param("chainId") String chainId, @Param("limit") int limit);

    Map<String, Object> findRevision(@Param("chainId") String chainId, @Param("revision") long revision);

    /** Fails on the unique key when another trader took {@code revision} first. */
    int insert(@Param("chainId") String chainId,
               @Param("revision") long revision,
               @Param("offsets") String offsets,
               @Param("batch") String batch,
               @Param("expiryKind") String expiryKind,
               @Param("expiryDay") LocalDate expiryDay,
               @Param("reason") String reason,
               @Param("operator") String operator,
               @Param("requestId") String requestId,
               @Param("baseRevision") long baseRevision);

    int markApplied(@Param("chainId") String chainId, @Param("revision") long revision);

    int markExpired(@Param("chainId") String chainId, @Param("revision") long revision);

    /** Latest revisions the centre service has not applied after {@code seconds}, not flagged yet. */
    List<Map<String, Object>> overdue(@Param("seconds") int seconds);

    int markTimeout(@Param("id") long id);
}
