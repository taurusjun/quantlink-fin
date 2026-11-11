package com.quantlink.fin.runner.db;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Map;

@Mapper
public interface DeploymentMapper {
    @Select("""
        SELECT d.strategy_id, d.strategy_version, d.target_agent_id, d.target_ors_id,
               d.account_id, s.strategy_type,
               -- The deployment pins a version; that version's config wins over the
               -- strategy default, otherwise "update version" never changes behaviour.
               COALESCE(v.config_json::text, s.config_json::text) AS config_json,
               o.order_channel, o.order_stream, o.cancel_channel, o.cancel_stream,
               o.update_channel, o.update_stream, o.trade_channel, o.trade_stream,
               o.md_channel, o.md_stream, o.fencing_token, o.venue_id
        FROM strategy_deployments d
        JOIN strategies s ON s.id = d.strategy_id
        LEFT JOIN strategy_versions v
               ON v.strategy_id = d.strategy_id AND v.version = d.strategy_version
        LEFT JOIN ors_instances o ON o.ors_id = d.target_ors_id
        WHERE d.deployment_id = #{id}
        """)
    Map<String, Object> load(@Param("id") long deploymentId);
}
