package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategySignalMapper {
    List<Map<String, Object>> listActiveStrategies();
}
