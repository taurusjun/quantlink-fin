package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface PairStateMapper {
    int upsertPairState(@Param("strategyId") String strategyId,
                        @Param("orsId") String orsId,
                        @Param("stateJson") String stateJson);

    List<Map<String, Object>> findPairState(@Param("strategyId") String strategyId);
}
