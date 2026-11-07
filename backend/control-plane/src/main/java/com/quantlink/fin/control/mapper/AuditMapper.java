package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AuditMapper {
    int insert(@Param("actor") String actor,
               @Param("action") String action,
               @Param("target") String target,
               @Param("payloadJson") String payloadJson);

    int insertWithRequest(@Param("actor") String actor,
                          @Param("action") String action,
                          @Param("target") String target,
                          @Param("payloadJson") String payloadJson,
                          @Param("requestId") String requestId);
}
