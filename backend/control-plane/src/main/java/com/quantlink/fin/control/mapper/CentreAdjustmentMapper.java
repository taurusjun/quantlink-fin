package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Manual adjustments of a chain's quote centre (docs/architecture/33 §5): the trader's
 * instructions, the receipts about them and the values the centre service priced with.
 * Stores what the trader and the runtime sent; derives nothing.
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

    /** @return 1 when stored, 0 for a repeat or a revision this database does not hold */
    int insertEvent(@Param("chainId") String chainId,
                    @Param("revision") long revision,
                    @Param("stage") String stage,
                    @Param("source") String source,
                    @Param("frameSeq") Long frameSeq,
                    @Param("frameTime") Instant frameTime,
                    @Param("detail") String detail);

    /**
     * Rows of {@code strike, forward, centreRaw, offset, centreAdjusted, thetaC}; one statement.
     * @return rows stored (a repeat stores none)
     */
    int insertValues(@Param("chainId") String chainId,
                     @Param("revision") long revision,
                     @Param("kind") String kind,
                     @Param("frameSeq") long frameSeq,
                     @Param("frameTime") Instant frameTime,
                     @Param("rows") List<Map<String, Object>> rows);

    /** Marks every earlier revision that was never applied as superseded. */
    int supersedeUnapplied(@Param("chainId") String chainId, @Param("revision") long revision);

    List<Map<String, Object>> eventsOf(@Param("chainId") String chainId, @Param("revisions") List<Long> revisions);

    List<Map<String, Object>> valuesOf(@Param("chainId") String chainId, @Param("revision") long revision);

    /** Strategies trading the chain that reported within {@code seconds}, with the revision each took. */
    List<Map<String, Object>> strategiesOfChain(@Param("chainId") String chainId, @Param("seconds") int seconds);

    /** Latest revisions not applied after {@code seconds}, not flagged yet. */
    List<Map<String, Object>> overdue(@Param("seconds") int seconds);
}
