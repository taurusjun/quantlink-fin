package com.quantlink.fin.runner.db;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface IndicatorDefMapper {
    @Select("""
        SELECT id, indicator_type, symbol
        FROM indicator_defs
        WHERE enabled AND indicator_type IN ('EMA', 'SPREAD')
        """)
    List<Map<String, Object>> enabledEmaSpread();
}
