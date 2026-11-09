package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface PortfolioSnapshotMapper {
    List<Map<String, Object>> latestAccountSnapshots();

    int insert(@Param("row") Map<String, Object> row);
}
