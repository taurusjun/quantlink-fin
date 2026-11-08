package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface ChangeApprovalMapper {
    Long insert(@Param("action") String action, @Param("target") String target,
                @Param("payloadJson") String payloadJson, @Param("requestedBy") String requestedBy);

    Map<String, Object> find(@Param("id") long id);

    Map<String, Object> findApproved(@Param("action") String action,
                                     @Param("target") String target,
                                     @Param("id") long id,
                                     @Param("approver") String approver);

    int approve(@Param("id") long id, @Param("approvedBy") String approvedBy);

    int reject(@Param("id") long id, @Param("rejectedBy") String rejectedBy);

    List<Map<String, Object>> list(@Param("status") String status);
}
