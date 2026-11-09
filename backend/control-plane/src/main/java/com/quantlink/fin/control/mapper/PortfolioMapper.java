package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;

import java.util.List;
import java.util.Map;

@Mapper
public interface PortfolioMapper {
    List<Map<String, Object>> listPositionRows();

    Map<String, Object> accountSummary();

    List<Map<String, Object>> latestAccountSnapshots();
}
