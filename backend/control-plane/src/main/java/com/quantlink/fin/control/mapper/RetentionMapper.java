package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface RetentionMapper {
    @Delete("DELETE FROM indicator_value_history WHERE event_as_of < now() - make_interval(days => #{days})")
    int deleteIndicatorHistory(@Param("days") int days);

    @Delete("DELETE FROM strategy_pnl_snapshot WHERE as_of < now() - make_interval(days => #{days})")
    int deletePnlSnapshots(@Param("days") int days);

    @Delete("DELETE FROM reconciliation_runs WHERE created_at < now() - make_interval(days => #{days})")
    int deleteReconciliationRuns(@Param("days") int days);

    @Select("SELECT pg_total_relation_size('indicator_value_history')")
    long indicatorHistoryBytes();

    @Select("SELECT pg_total_relation_size('strategy_pnl_snapshot')")
    long pnlSnapshotBytes();

    @Select("SELECT pg_total_relation_size('reconciliation_runs')")
    long reconciliationRunsBytes();
}
